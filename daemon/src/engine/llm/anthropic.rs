//! Anthropic Messages API streaming SSE adapter (with extended thinking & prompt caching).

use super::{
    classify_http_error, parse_retry_after, LlmContentPart, LlmError, LlmMessage, LlmRequest,
    LlmToolCall, StreamEvent, TokenUsage,
};
use crate::providers::CustomProvider;
use futures_util::StreamExt;
use reqwest::Client;
use serde_json::{json, Value};
use std::collections::BTreeMap;
use std::time::Duration;
use tokio::sync::{mpsc, watch};

pub async fn stream_messages(
    http: &Client,
    provider: &CustomProvider,
    api_key: &str,
    req: &LlmRequest,
    stall_timeout: Duration,
    mut cancel_rx: watch::Receiver<bool>,
    tx: mpsc::Sender<StreamEvent>,
) -> Result<(), LlmError> {
    let url = format!("{}/messages", provider.api_base());
    let mut messages: Vec<Value> = Vec::new();

    // Anthropic requires alternating user/assistant roles; coalesce adjacent tool results into one user turn.
    for msg in &req.messages {
        match msg {
            LlmMessage::User { parts } => {
                let blocks: Vec<Value> = parts
                    .iter()
                    .map(|p| match p {
                        LlmContentPart::Text(t) => json!({ "type": "text", "text": t }),
                        LlmContentPart::ImageBase64 { mime_type, data } => json!({
                            "type": "image",
                            "source": {
                                "type": "base64",
                                "media_type": mime_type,
                                "data": data
                            }
                        }),
                    })
                    .collect();
                push_coalesced(&mut messages, "user", blocks);
            }
            LlmMessage::Assistant {
                text, tool_calls, ..
            } => {
                let mut blocks = Vec::new();
                if !text.is_empty() {
                    blocks.push(json!({ "type": "text", "text": text }));
                }
                for tc in tool_calls {
                    blocks.push(json!({
                        "type": "tool_use",
                        "id": tc.id,
                        "name": tc.name,
                        "input": tc.arguments
                    }));
                }
                if blocks.is_empty() {
                    blocks.push(json!({ "type": "text", "text": "" }));
                }
                push_coalesced(&mut messages, "assistant", blocks);
            }
            LlmMessage::ToolResult {
                tool_call_id,
                content,
                is_error,
                ..
            } => {
                push_coalesced(
                    &mut messages,
                    "user",
                    vec![json!({
                        "type": "tool_result",
                        "tool_use_id": tool_call_id,
                        "content": content,
                        "is_error": is_error
                    })],
                );
            }
        }
    }

    let mut max_tokens = req.max_tokens.max(1024);
    let thinking_budget = req.thinking.anthropic_budget_tokens().filter(|_| {
        let m = req.model.to_ascii_lowercase();
        m.contains("claude") || m.contains("sonnet") || m.contains("opus") || m.contains("haiku-4")
    });
    if let Some(budget) = thinking_budget {
        if max_tokens <= budget {
            max_tokens = budget + 4096;
        }
    }

    let mut body = json!({
        "model": req.model,
        "max_tokens": max_tokens,
        "stream": true,
        "messages": messages
    });

    if !req.system_prompt.trim().is_empty() {
        body["system"] = json!([{
            "type": "text",
            "text": req.system_prompt,
            "cache_control": { "type": "ephemeral" }
        }]);
    }

    if !req.tools.is_empty() {
        let mut tools: Vec<Value> = req
            .tools
            .iter()
            .map(|t| {
                json!({
                    "name": t.name,
                    "description": t.description,
                    "input_schema": t.parameters
                })
            })
            .collect();
        if let Some(last) = tools.last_mut().and_then(Value::as_object_mut) {
            last.insert("cache_control".into(), json!({ "type": "ephemeral" }));
        }
        body["tools"] = Value::Array(tools);
    }

    if let Some(budget) = thinking_budget {
        body["thinking"] = json!({
            "type": "enabled",
            "budget_tokens": budget
        });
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
    let mut tool_acc: BTreeMap<usize, (String, String, String)> = BTreeMap::new();
    let mut usage = TokenUsage::default();
    let mut stop_reason = String::from("end_turn");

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
            if data.is_empty() {
                continue;
            }
            let Ok(val) = serde_json::from_str::<Value>(data) else {
                continue;
            };
            let etype = val.get("type").and_then(Value::as_str).unwrap_or("");
            match etype {
                "message_start" => {
                    if let Some(u) = val.get("message").and_then(|m| m.get("usage")) {
                        usage.input_tokens = u.get("input_tokens").and_then(Value::as_u64).unwrap_or(0);
                        usage.cache_read_tokens = u
                            .get("cache_read_input_tokens")
                            .and_then(Value::as_u64)
                            .unwrap_or(0);
                    }
                }
                "content_block_start" => {
                    let idx = val.get("index").and_then(Value::as_u64).unwrap_or(0) as usize;
                    if let Some(cb) = val.get("content_block") {
                        if cb.get("type").and_then(Value::as_str) == Some("tool_use") {
                            let id = cb
                                .get("id")
                                .and_then(Value::as_str)
                                .unwrap_or("")
                                .to_string();
                            let name = cb
                                .get("name")
                                .and_then(Value::as_str)
                                .unwrap_or("")
                                .to_string();
                            tool_acc.insert(idx, (id, name, String::new()));
                        }
                    }
                }
                "content_block_delta" => {
                    let idx = val.get("index").and_then(Value::as_u64).unwrap_or(0) as usize;
                    if let Some(delta) = val.get("delta") {
                        match delta.get("type").and_then(Value::as_str).unwrap_or("") {
                            "text_delta" => {
                                if let Some(t) = delta.get("text").and_then(Value::as_str) {
                                    if !t.is_empty() {
                                        let _ = tx.send(StreamEvent::TextDelta(t.to_string())).await;
                                    }
                                }
                            }
                            "thinking_delta" => {
                                if let Some(t) = delta.get("thinking").and_then(Value::as_str) {
                                    if !t.is_empty() {
                                        let _ = tx.send(StreamEvent::ThoughtDelta(t.to_string())).await;
                                    }
                                }
                            }
                            "input_json_delta" => {
                                if let Some(part) = delta.get("partial_json").and_then(Value::as_str) {
                                    if let Some(entry) = tool_acc.get_mut(&idx) {
                                        entry.2.push_str(part);
                                    }
                                }
                            }
                            _ => {}
                        }
                    }
                }
                "content_block_stop" => {
                    let idx = val.get("index").and_then(Value::as_u64).unwrap_or(0) as usize;
                    if let Some((id, name, raw)) = tool_acc.remove(&idx) {
                        if !name.is_empty() {
                            let arguments = if raw.trim().is_empty() {
                                json!({})
                            } else {
                                serde_json::from_str(&raw).unwrap_or_else(|_| json!({}))
                            };
                            let _ = tx
                                .send(StreamEvent::ToolCall(LlmToolCall {
                                    id: if id.is_empty() {
                                        format!("toolu_{}", &uuid::Uuid::new_v4().to_string()[..12])
                                    } else {
                                        id
                                    },
                                    name,
                                    arguments,
                                    thought_signature: None,
                                }))
                                .await;
                        }
                    }
                }
                "message_delta" => {
                    if let Some(sr) = val
                        .get("delta")
                        .and_then(|d| d.get("stop_reason"))
                        .and_then(Value::as_str)
                    {
                        stop_reason = sr.to_string();
                    }
                    if let Some(u) = val.get("usage") {
                        if let Some(out) = u.get("output_tokens").and_then(Value::as_u64) {
                            usage.output_tokens = out;
                        }
                    }
                }
                "error" => {
                    let msg = val
                        .get("error")
                        .and_then(|e| e.get("message"))
                        .and_then(Value::as_str)
                        .unwrap_or("Anthropic stream error");
                    return Err(LlmError::Transient(msg.to_string()));
                }
                _ => {}
            }
        }
    }

    for (_, (id, name, raw)) in tool_acc {
        if !name.is_empty() {
            let arguments = serde_json::from_str(&raw).unwrap_or_else(|_| json!({}));
            let _ = tx
                .send(StreamEvent::ToolCall(LlmToolCall {
                    id,
                    name,
                    arguments,
                    thought_signature: None,
                }))
                .await;
        }
    }

    if usage.input_tokens > 0 || usage.output_tokens > 0 {
        let _ = tx.send(StreamEvent::Usage(usage)).await;
    }
    let _ = tx.send(StreamEvent::Done { stop_reason }).await;
    Ok(())
}

fn push_coalesced(messages: &mut Vec<Value>, role: &str, mut blocks: Vec<Value>) {
    if let Some(last) = messages.last_mut() {
        if last.get("role").and_then(Value::as_str) == Some(role) {
            if let Some(arr) = last.get_mut("content").and_then(Value::as_array_mut) {
                arr.append(&mut blocks);
                return;
            }
        }
    }
    messages.push(json!({
        "role": role,
        "content": blocks
    }));
}
