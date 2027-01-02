//! Google Gemini streaming SSE adapter (`streamGenerateContent?alt=sse`).

use super::{
    classify_http_error, parse_retry_after, LlmContentPart, LlmError, LlmMessage, LlmRequest,
    LlmToolCall, StreamEvent, ThinkingLevel, TokenUsage,
};
use crate::providers::CustomProvider;
use futures_util::StreamExt;
use reqwest::Client;
use serde_json::{json, Value};
use std::time::Duration;
use tokio::sync::{mpsc, watch};

pub async fn stream_generate_content(
    http: &Client,
    provider: &CustomProvider,
    api_key: &str,
    req: &LlmRequest,
    stall_timeout: Duration,
    mut cancel_rx: watch::Receiver<bool>,
    tx: mpsc::Sender<StreamEvent>,
) -> Result<(), LlmError> {
    let model_segment = req.model.strip_prefix("models/").unwrap_or(&req.model);
    let url = format!(
        "{}/models/{}:streamGenerateContent?alt=sse",
        provider.api_base(),
        model_segment
    );

    let mut contents: Vec<Value> = Vec::new();
    for msg in &req.messages {
        match msg {
            LlmMessage::User { parts } => {
                let gparts: Vec<Value> = parts
                    .iter()
                    .map(|p| match p {
                        LlmContentPart::Text(t) => json!({ "text": t }),
                        LlmContentPart::ImageBase64 { mime_type, data } => json!({
                            "inlineData": {
                                "mimeType": mime_type,
                                "data": data
                            }
                        }),
                    })
                    .collect();
                push_coalesced(&mut contents, "user", gparts);
            }
            LlmMessage::Assistant {
                text, tool_calls, ..
            } => {
                let mut gparts = Vec::new();
                if !text.is_empty() {
                    gparts.push(json!({ "text": text }));
                }
                for tc in tool_calls {
                    gparts.push(json!({
                        "functionCall": {
                            "name": tc.name,
                            "args": tc.arguments
                        }
                    }));
                }
                if gparts.is_empty() {
                    gparts.push(json!({ "text": "" }));
                }
                push_coalesced(&mut contents, "model", gparts);
            }
            LlmMessage::ToolResult {
                tool_name,
                content,
                is_error,
                ..
            } => {
                let response_obj = if *is_error {
                    json!({ "error": content })
                } else {
                    json!({ "result": content })
                };
                push_coalesced(
                    &mut contents,
                    "user",
                    vec![json!({
                        "functionResponse": {
                            "name": tool_name,
                            "response": response_obj
                        }
                    })],
                );
            }
        }
    }

    let mut gen_cfg = json!({
        "maxOutputTokens": req.max_tokens
    });

    let lower = model_segment.to_ascii_lowercase();
    if lower.contains("gemini-2.5") || lower.contains("gemini-3") || lower.contains("thinking") {
        let budget = match req.thinking {
            ThinkingLevel::Off => Some(0),
            ThinkingLevel::Low => Some(2048),
            ThinkingLevel::Medium => Some(8192),
            ThinkingLevel::High => Some(16384),
            ThinkingLevel::XHigh => Some(24576),
            ThinkingLevel::Max => Some(32768),
        };
        if let Some(b) = budget {
            gen_cfg["thinkingConfig"] = json!({
                "thinkingBudget": b,
                "includeThoughts": b > 0
            });
        }
    }

    let mut body = json!({
        "contents": contents,
        "generationConfig": gen_cfg
    });

    if !req.system_prompt.trim().is_empty() {
        body["systemInstruction"] = json!({
            "parts": [{ "text": req.system_prompt }]
        });
    }

    if !req.tools.is_empty() {
        let decls: Vec<Value> = req
            .tools
            .iter()
            .map(|t| {
                json!({
                    "name": t.name,
                    "description": t.description,
                    "parameters": sanitize_gemini_schema(&t.parameters)
                })
            })
            .collect();
        body["tools"] = json!([{ "functionDeclarations": decls }]);
    }

    if *cancel_rx.borrow() {
        return Err(LlmError::Cancelled);
    }
    let req_builder = provider
        .authorize_with_key(http.post(&url), api_key)
        .header("Accept", "text/event-stream")
        .json(&body);

    let resp = tokio::select! {
        biased;
        _ = cancel_rx.changed() => {
            if *cancel_rx.borrow() {
                return Err(LlmError::Cancelled);
            }
            return Err(LlmError::Transient("Cancelled signal changed".into()));
        }
        r = req_builder.send() => r.map_err(|e| LlmError::Transient(format!("Network error: {e}")))?,
    };

    if !resp.status().is_success() {
        let status = resp.status().as_u16();
        let retry_after = parse_retry_after(resp.headers());
        let text = resp.text().await.unwrap_or_default();
        return Err(classify_http_error(status, &text, retry_after));
    }

    let mut stream = resp.bytes_stream();
    let mut buf = String::new();
    let mut stop_reason = String::from("STOP");

    loop {
        let next_chunk = tokio::select! {
            biased;
            _ = cancel_rx.changed() => {
                if *cancel_rx.borrow() {
                    return Err(LlmError::Cancelled);
                }
                continue;
            }
            chunk = tokio::time::timeout(stall_timeout, stream.next()) => {
                match chunk {
                    Ok(Some(Ok(bytes))) => bytes,
                    Ok(Some(Err(e))) => return Err(LlmError::Transient(format!("Stream read error: {e}"))),
                    Ok(None) => break,
                    Err(_) => return Err(LlmError::Transient(format!("Stream stalled for {}s", stall_timeout.as_secs()))),
                }
            }
        };

        buf.push_str(&String::from_utf8_lossy(&next_chunk));
        while let Some(pos) = buf.find('\n') {
            let line = buf[..pos].trim_end_matches('\r').to_string();
            buf.drain(..=pos);
            let Some(data) = line.strip_prefix("data:").map(str::trim) else {
                continue;
            };
            if data.is_empty() || data == "[DONE]" {
                continue;
            }
            let Ok(val) = serde_json::from_str::<Value>(data) else {
                continue;
            };
            if let Some(u) = val.get("usageMetadata") {
                let input = u.get("promptTokenCount").and_then(Value::as_u64).unwrap_or(0);
                let output = u
                    .get("candidatesTokenCount")
                    .and_then(Value::as_u64)
                    .unwrap_or(0);
                let cache = u
                    .get("cachedContentTokenCount")
                    .and_then(Value::as_u64)
                    .unwrap_or(0);
                if input > 0 || output > 0 {
                    let _ = tx
                        .send(StreamEvent::Usage(TokenUsage {
                            input_tokens: input,
                            output_tokens: output,
                            cache_read_tokens: cache,
                        }))
                        .await;
                }
            }
            let Some(cand) = val
                .get("candidates")
                .and_then(Value::as_array)
                .and_then(|a| a.first())
            else {
                continue;
            };
            if let Some(fr) = cand.get("finishReason").and_then(Value::as_str) {
                if !fr.is_empty() {
                    stop_reason = fr.to_string();
                }
            }
            let Some(parts) = cand
                .get("content")
                .and_then(|c| c.get("parts"))
                .and_then(Value::as_array)
            else {
                continue;
            };
            for part in parts {
                let is_thought = part.get("thought").and_then(Value::as_bool).unwrap_or(false);
                if let Some(text) = part.get("text").and_then(Value::as_str) {
                    if !text.is_empty() {
                        if is_thought {
                            let _ = tx.send(StreamEvent::ThoughtDelta(text.to_string())).await;
                        } else {
                            let _ = tx.send(StreamEvent::TextDelta(text.to_string())).await;
                        }
                    }
                }
                if let Some(fc) = part.get("functionCall") {
                    let name = fc
                        .get("name")
                        .and_then(Value::as_str)
                        .unwrap_or("")
                        .to_string();
                    if !name.is_empty() {
                        let args = fc.get("args").cloned().unwrap_or_else(|| json!({}));
                        let id = fc
                            .get("id")
                            .and_then(Value::as_str)
                            .filter(|s| !s.is_empty())
                            .map(str::to_string)
                            .unwrap_or_else(|| {
                                format!("gcall_{}", &uuid::Uuid::new_v4().to_string()[..12])
                            });
                        let _ = tx
                            .send(StreamEvent::ToolCall(LlmToolCall {
                                id,
                                name,
                                arguments: args,
                            }))
                            .await;
                    }
                }
            }
        }
    }

    let _ = tx.send(StreamEvent::Done { stop_reason }).await;
    Ok(())
}

fn push_coalesced(contents: &mut Vec<Value>, role: &str, mut parts: Vec<Value>) {
    if let Some(last) = contents.last_mut() {
        if last.get("role").and_then(Value::as_str) == Some(role) {
            if let Some(arr) = last.get_mut("parts").and_then(Value::as_array_mut) {
                arr.append(&mut parts);
                return;
            }
        }
    }
    contents.push(json!({
        "role": role,
        "parts": parts
    }));
}

/// Gemini rejects JSON Schema fields like `additionalProperties` and `$schema`.
fn sanitize_gemini_schema(val: &Value) -> Value {
    match val {
        Value::Object(map) => {
            let mut clean = serde_json::Map::new();
            for (k, v) in map {
                if matches!(k.as_str(), "additionalProperties" | "$schema" | "default") {
                    continue;
                }
                clean.insert(k.clone(), sanitize_gemini_schema(v));
            }
            Value::Object(clean)
        }
        Value::Array(arr) => Value::Array(arr.iter().map(sanitize_gemini_schema).collect()),
        other => other.clone(),
    }
}
