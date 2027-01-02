//! Shared Google Gemini wire core (`GenerateContentRequest` + `streamGenerateContent?alt=sse`).
//!
//! Used as Single Source of Truth by both:
//! - Direct Gemini-compatible custom providers (`stream_generate_content`)
//! - Agy Cloud Code PA transport (`agy_ccpa`, which wraps the same request/SSE payloads)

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

/// Official Google sentinel accepted by Gemini 3/4 endpoints when replaying
/// unsigned `functionCall` parts (e.g., cross-model handoff or legacy transcripts).
pub const SKIP_THOUGHT_SIGNATURE: &str = "skip_thought_signature_validator";

#[derive(Debug, Clone, Copy, Default)]
pub struct GeminiRequestOptions {
    /// Emit `functionCall.id` and `functionResponse.id` (required by Claude-via-Antigravity).
    pub include_tool_call_ids: bool,
    /// Attach `SKIP_THOUGHT_SIGNATURE` to unsigned Gemini `functionCall` parts on replay.
    pub fallback_thought_signature: bool,
    /// Enable Claude-via-Antigravity compatibility (`VALIDATED` toolConfig, safe maxOutputTokens).
    pub claude_compat: bool,
    /// Emit `thinkingConfig.includeThoughts` without overriding server-side variant budgets
    /// (used when effort is already encoded in the model variant ID, e.g. `gemini-4-neon-high`).
    pub omit_thinking_budget: bool,
}

/// Build a standard Gemini `GenerateContentRequest` JSON payload.
pub fn build_generate_content_body(
    req: &LlmRequest,
    model_segment: &str,
    opts: GeminiRequestOptions,
) -> Value {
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
                    let mut fc = json!({
                        "name": tc.name,
                        "args": tc.arguments
                    });
                    if opts.include_tool_call_ids && !tc.id.trim().is_empty() {
                        fc["id"] = json!(tc.id);
                    }
                    let mut part = json!({ "functionCall": fc });
                    if let Some(ref sig) = tc.thought_signature {
                        if !sig.is_empty() && !opts.claude_compat {
                            part["thoughtSignature"] = json!(sig);
                        }
                    } else if opts.fallback_thought_signature && !opts.claude_compat {
                        part["thoughtSignature"] = json!(SKIP_THOUGHT_SIGNATURE);
                    }
                    gparts.push(part);
                }
                if gparts.is_empty() {
                    gparts.push(json!({ "text": "" }));
                }
                push_coalesced(&mut contents, "model", gparts);
            }
            LlmMessage::ToolResult {
                tool_call_id,
                tool_name,
                content,
                is_error,
            } => {
                let response_obj = if *is_error {
                    json!({ "error": content })
                } else {
                    json!({ "result": content })
                };
                let mut fr = json!({
                    "name": tool_name,
                    "response": response_obj
                });
                if opts.include_tool_call_ids && !tool_call_id.trim().is_empty() {
                    fr["id"] = json!(tool_call_id);
                }
                push_coalesced(&mut contents, "user", vec![json!({ "functionResponse": fr })]);
            }
        }
    }

    let mut max_output_tokens = req.max_tokens;
    let mut gen_cfg = json!({
        "maxOutputTokens": max_output_tokens
    });

    let lower = model_segment.to_ascii_lowercase();
    let supports_thinking = opts.claude_compat
        || lower.contains("gemini-2.5")
        || lower.contains("gemini-3")
        || lower.contains("gemini-4")
        || lower.contains("neon")
        || lower.contains("helium")
        || lower.contains("hydrogen")
        || lower.contains("carbon")
        || lower.contains("argon")
        || lower.contains("thinking");

    if supports_thinking {
        if opts.omit_thinking_budget && !opts.claude_compat {
            if req.thinking != ThinkingLevel::Off {
                gen_cfg["thinkingConfig"] = json!({
                    "includeThoughts": true
                });
            }
        } else {
            let budget = match req.thinking {
                ThinkingLevel::Off => 0,
                ThinkingLevel::Low => 2048,
                ThinkingLevel::Medium => 8192,
                ThinkingLevel::High => 16384,
                ThinkingLevel::XHigh => 24576,
                ThinkingLevel::Max => 32768,
            };
            if opts.claude_compat {
                if budget > 0 {
                    // Claude thinking endpoints require maxOutputTokens > thinkingBudget
                    if max_output_tokens <= budget {
                        max_output_tokens = budget.saturating_add(8192);
                        gen_cfg["maxOutputTokens"] = json!(max_output_tokens);
                    }
                    gen_cfg["thinkingConfig"] = json!({
                        "thinkingBudget": budget,
                        "includeThoughts": true
                    });
                }
            } else {
                gen_cfg["thinkingConfig"] = json!({
                    "thinkingBudget": budget,
                    "includeThoughts": budget > 0
                });
            }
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
        if opts.claude_compat {
            body["toolConfig"] = json!({
                "functionCallingConfig": {
                    "mode": "VALIDATED"
                }
            });
        }
    }

    body
}

/// Parse a Gemini (or Cloud Code PA wrapped) SSE response stream into `StreamEvent`s.
pub async fn parse_gemini_sse_stream(
    resp: reqwest::Response,
    stall_timeout: Duration,
    mut cancel_rx: watch::Receiver<bool>,
    tx: mpsc::Sender<StreamEvent>,
    unwrap_envelope: bool,
) -> Result<(), LlmError> {
    let mut stream = resp.bytes_stream();
    let mut buf = String::new();
    let mut stop_reason = String::from("STOP");
    let mut last_thought_sig: Option<String> = None;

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
            let Ok(raw_val) = serde_json::from_str::<Value>(data) else {
                continue;
            };

            if let Some(err_obj) = raw_val.get("error").filter(|v| v.is_object()) {
                let code = err_obj.get("code").and_then(Value::as_u64).unwrap_or(500) as u16;
                return Err(classify_http_error(code, data, None));
            }

            let val = if unwrap_envelope {
                raw_val.get("response").unwrap_or(&raw_val)
            } else {
                &raw_val
            };

            if let Some(u) = val.get("usageMetadata") {
                let input = u.get("promptTokenCount").and_then(Value::as_u64).unwrap_or(0);
                let cand_out = u
                    .get("candidatesTokenCount")
                    .and_then(Value::as_u64)
                    .unwrap_or(0);
                let thought_out = u
                    .get("thoughtsTokenCount")
                    .and_then(Value::as_u64)
                    .unwrap_or(0);
                let output = cand_out.saturating_add(thought_out);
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
                let part_sig = part
                    .get("thoughtSignature")
                    .and_then(Value::as_str)
                    .filter(|s| !s.is_empty())
                    .map(str::to_string);
                if part_sig.is_some() {
                    last_thought_sig = part_sig.clone();
                }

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
                        let thought_signature = part_sig.or_else(|| last_thought_sig.take());
                        let _ = tx
                            .send(StreamEvent::ToolCall(LlmToolCall {
                                id,
                                name,
                                arguments: args,
                                thought_signature,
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

/// Direct Gemini API streaming adapter (`{base}/models/{model}:streamGenerateContent?alt=sse`).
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

    let lower = model_segment.to_ascii_lowercase();
    let body = build_generate_content_body(
        req,
        model_segment,
        GeminiRequestOptions {
            include_tool_call_ids: false,
            fallback_thought_signature: lower.contains("gemini-3") || lower.contains("gemini-4"),
            claude_compat: false,
            omit_thinking_budget: false,
        },
    );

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

    parse_gemini_sse_stream(resp, stall_timeout, cancel_rx, tx, false).await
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

/// Gemini & Vertex reject JSON Schema keywords like `additionalProperties`, `$schema`, `default`, `const`.
pub fn sanitize_gemini_schema(val: &Value) -> Value {
    match val {
        Value::Object(map) => {
            let mut clean = serde_json::Map::new();
            for (k, v) in map {
                if matches!(
                    k.as_str(),
                    "additionalProperties"
                        | "$schema"
                        | "default"
                        | "const"
                        | "$id"
                        | "$comment"
                        | "examples"
                ) {
                    continue;
                }
                clean.insert(k.clone(), sanitize_gemini_schema(v));
            }
            if clean.get("type").and_then(Value::as_str) == Some("object")
                && !clean.contains_key("properties")
            {
                clean.insert("properties".to_string(), json!({}));
            }
            Value::Object(clean)
        }
        Value::Array(arr) => Value::Array(arr.iter().map(sanitize_gemini_schema).collect()),
        other => other.clone(),
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::engine::llm::LlmToolDef;

    fn sample_req() -> LlmRequest {
        LlmRequest {
            model: "gemini-4-neon-high".into(),
            system_prompt: "Be concise.".into(),
            messages: vec![
                LlmMessage::User {
                    parts: vec![LlmContentPart::Text("Check status".into())],
                },
                LlmMessage::Assistant {
                    text: String::new(),
                    thought: String::new(),
                    tool_calls: vec![
                        LlmToolCall {
                            id: "toolu_1".into(),
                            name: "status".into(),
                            arguments: json!({}),
                            thought_signature: Some("sig_abc".into()),
                        },
                        LlmToolCall {
                            id: "toolu_2".into(),
                            name: "ping".into(),
                            arguments: json!({ "msg": "hi" }),
                            thought_signature: None,
                        },
                    ],
                },
                LlmMessage::ToolResult {
                    tool_call_id: "toolu_1".into(),
                    tool_name: "status".into(),
                    content: "ok".into(),
                    is_error: false,
                },
            ],
            tools: vec![LlmToolDef {
                name: "status".into(),
                description: "Get status".into(),
                parameters: json!({
                    "$schema": "http://json-schema.org/draft-07/schema#",
                    "type": "object",
                    "additionalProperties": false
                }),
            }],
            thinking: ThinkingLevel::High,
            max_tokens: 8192,
        }
    }

    #[test]
    fn gemini_body_preserves_thought_signature_and_fallback_sentinel() {
        let req = sample_req();
        let body = build_generate_content_body(
            &req,
            "gemini-4-neon-high",
            GeminiRequestOptions {
                include_tool_call_ids: false,
                fallback_thought_signature: true,
                claude_compat: false,
                omit_thinking_budget: true,
            },
        );
        let parts = body["contents"][1]["parts"].as_array().unwrap();
        assert_eq!(parts[0]["thoughtSignature"], "sig_abc");
        assert_eq!(parts[1]["thoughtSignature"], SKIP_THOUGHT_SIGNATURE);
        assert!(body["generationConfig"]["thinkingConfig"]["includeThoughts"].as_bool() == Some(true));
        assert!(body["generationConfig"]["thinkingConfig"].get("thinkingBudget").is_none());
        let params = &body["tools"][0]["functionDeclarations"][0]["parameters"];
        assert!(params.get("$schema").is_none());
        assert!(params.get("additionalProperties").is_none());
        assert!(params.get("properties").is_some());
    }

    #[test]
    fn claude_compat_body_sets_ids_validated_mode_and_safe_max_tokens() {
        let req = sample_req();
        let body = build_generate_content_body(
            &req,
            "claude-sonnet-5-5-high",
            GeminiRequestOptions {
                include_tool_call_ids: true,
                fallback_thought_signature: false,
                claude_compat: true,
                omit_thinking_budget: false,
            },
        );
        let parts = body["contents"][1]["parts"].as_array().unwrap();
        assert_eq!(parts[0]["functionCall"]["id"], "toolu_1");
        assert!(parts[0].get("thoughtSignature").is_none());
        assert_eq!(body["contents"][2]["parts"][0]["functionResponse"]["id"], "toolu_1");
        assert_eq!(body["toolConfig"]["functionCallingConfig"]["mode"], "VALIDATED");
        let max_out = body["generationConfig"]["maxOutputTokens"].as_u64().unwrap();
        let budget = body["generationConfig"]["thinkingConfig"]["thinkingBudget"].as_u64().unwrap();
        assert!(max_out > budget);
    }
}
