//! OpenAI Chat Completions & OpenAI Responses streaming SSE adapters.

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

pub async fn stream_chat_completions(
    http: &Client,
    provider: &CustomProvider,
    api_key: &str,
    req: &LlmRequest,
    stall_timeout: Duration,
    mut cancel_rx: watch::Receiver<bool>,
    tx: mpsc::Sender<StreamEvent>,
) -> Result<(), LlmError> {
    let url = format!("{}/chat/completions", provider.api_base());
    let mut messages = Vec::new();
    if !req.system_prompt.trim().is_empty() {
        messages.push(json!({
            "role": "system",
            "content": req.system_prompt
        }));
    }

    for msg in &req.messages {
        match msg {
            LlmMessage::User { parts } => {
                if parts.len() == 1 {
                    if let LlmContentPart::Text(t) = &parts[0] {
                        messages.push(json!({ "role": "user", "content": t }));
                        continue;
                    }
                }
                let content: Vec<Value> = parts
                    .iter()
                    .map(|p| match p {
                        LlmContentPart::Text(t) => json!({ "type": "text", "text": t }),
                        LlmContentPart::ImageBase64 { mime_type, data } => json!({
                            "type": "image_url",
                            "image_url": { "url": format!("data:{mime_type};base64,{data}") }
                        }),
                    })
                    .collect();
                messages.push(json!({ "role": "user", "content": content }));
            }
            LlmMessage::Assistant {
                text, tool_calls, ..
            } => {
                let mut obj = serde_json::Map::new();
                obj.insert("role".into(), json!("assistant"));
                if !text.is_empty() {
                    obj.insert("content".into(), json!(text));
                } else if tool_calls.is_empty() {
                    obj.insert("content".into(), json!(""));
                } else {
                    obj.insert("content".into(), Value::Null);
                }
                if !tool_calls.is_empty() {
                    let calls: Vec<Value> = tool_calls
                        .iter()
                        .map(|tc| {
                            json!({
                                "id": tc.id,
                                "type": "function",
                                "function": {
                                    "name": tc.name,
                                    "arguments": serde_json::to_string(&tc.arguments).unwrap_or_else(|_| "{}".to_string())
                                }
                            })
                        })
                        .collect();
                    obj.insert("tool_calls".into(), Value::Array(calls));
                }
                messages.push(Value::Object(obj));
            }
            LlmMessage::ToolResult {
                tool_call_id,
                content,
                ..
            } => {
                messages.push(json!({
                    "role": "tool",
                    "tool_call_id": tool_call_id,
                    "content": content
                }));
            }
        }
    }

    let mut body = json!({
        "model": req.model,
        "messages": messages,
        "stream": true,
        "stream_options": { "include_usage": true },
        "max_tokens": req.max_tokens
    });

    if !req.tools.is_empty() {
        let tools: Vec<Value> = req
            .tools
            .iter()
            .map(|t| {
                json!({
                    "type": "function",
                    "function": {
                        "name": t.name,
                        "description": t.description,
                        "parameters": t.parameters
                    }
                })
            })
            .collect();
        body["tools"] = Value::Array(tools);
        body["tool_choice"] = json!("auto");
    }

    if let Some(effort) = req.thinking.openai_effort_for_model(&req.model) {
        let lower = req.model.to_ascii_lowercase();
        if lower.contains("o1")
            || lower.contains("o3")
            || lower.contains("o4")
            || lower.contains("gpt-5")
            || lower.contains("gpt-6")
            || lower.contains("astra")
            || lower.contains("codex")
            || lower.contains("reason")
            || lower.contains("r1")
            || lower.contains("think")
        {
            body["reasoning_effort"] = json!(effort);
        }
    }

    let resp = send_request(http, provider, api_key, &url, &body, &mut cancel_rx).await?;
    let mut stream = resp.bytes_stream();
    let mut buf = String::new();
    let mut tool_acc: BTreeMap<usize, (String, String, String)> = BTreeMap::new();
    let mut stop_reason = String::from("stop");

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
            if data == "[DONE]" {
                break;
            }
            let Ok(val) = serde_json::from_str::<Value>(data) else {
                continue;
            };
            if let Some(usage) = val.get("usage").filter(|u| u.is_object()) {
                let input = usage.get("prompt_tokens").and_then(Value::as_u64).unwrap_or(0);
                let output = usage.get("completion_tokens").and_then(Value::as_u64).unwrap_or(0);
                let cache = usage
                    .get("prompt_tokens_details")
                    .and_then(|d| d.get("cached_tokens"))
                    .and_then(Value::as_u64)
                    .unwrap_or(0);
                let _ = tx
                    .send(StreamEvent::Usage(TokenUsage {
                        input_tokens: input,
                        output_tokens: output,
                        cache_read_tokens: cache,
                    }))
                    .await;
            }
            let Some(choice) = val.get("choices").and_then(Value::as_array).and_then(|a| a.first()) else {
                continue;
            };
            if let Some(fr) = choice.get("finish_reason").and_then(Value::as_str) {
                if !fr.is_empty() {
                    stop_reason = fr.to_string();
                }
            }
            let Some(delta) = choice.get("delta").and_then(Value::as_object) else {
                continue;
            };
            if let Some(reasoning) = delta
                .get("reasoning_content")
                .or_else(|| delta.get("reasoning"))
                .and_then(Value::as_str)
            {
                if !reasoning.is_empty() {
                    let _ = tx.send(StreamEvent::ThoughtDelta(reasoning.to_string())).await;
                }
            }
            if let Some(content) = delta.get("content").and_then(Value::as_str) {
                if !content.is_empty() {
                    let _ = tx.send(StreamEvent::TextDelta(content.to_string())).await;
                }
            }
            if let Some(tcs) = delta.get("tool_calls").and_then(Value::as_array) {
                for tc in tcs {
                    let idx = tc.get("index").and_then(Value::as_u64).unwrap_or(0) as usize;
                    let entry = tool_acc.entry(idx).or_insert_with(|| {
                        (
                            format!("call_{}", &uuid::Uuid::new_v4().to_string()[..12]),
                            String::new(),
                            String::new(),
                        )
                    });
                    if let Some(id) = tc.get("id").and_then(Value::as_str).filter(|s| !s.is_empty()) {
                        entry.0 = id.to_string();
                    }
                    if let Some(func) = tc.get("function") {
                        if let Some(name) = func.get("name").and_then(Value::as_str) {
                            entry.1.push_str(name);
                        }
                        if let Some(args) = func.get("arguments").and_then(Value::as_str) {
                            entry.2.push_str(args);
                        }
                    }
                }
            }
        }
    }

    for (_, (id, name, args_str)) in tool_acc {
        if name.trim().is_empty() {
            continue;
        }
        let arguments = serde_json::from_str::<Value>(&args_str).unwrap_or_else(|_| json!({}));
        let _ = tx
            .send(StreamEvent::ToolCall(LlmToolCall {
                id,
                name: name.trim().to_string(),
                arguments,
                thought_signature: None,
            }))
            .await;
    }

    let _ = tx.send(StreamEvent::Done { stop_reason }).await;
    Ok(())
}

pub async fn stream_responses(
    http: &Client,
    provider: &CustomProvider,
    api_key: &str,
    req: &LlmRequest,
    stall_timeout: Duration,
    mut cancel_rx: watch::Receiver<bool>,
    tx: mpsc::Sender<StreamEvent>,
) -> Result<(), LlmError> {
    let url = format!("{}/responses", provider.api_base());
    let mut input_items = Vec::new();

    for msg in &req.messages {
        match msg {
            LlmMessage::User { parts } => {
                let content: Vec<Value> = parts
                    .iter()
                    .map(|p| match p {
                        LlmContentPart::Text(t) => json!({ "type": "input_text", "text": t }),
                        LlmContentPart::ImageBase64 { mime_type, data } => json!({
                            "type": "input_image",
                            "image_url": format!("data:{mime_type};base64,{data}")
                        }),
                    })
                    .collect();
                input_items.push(json!({ "role": "user", "content": content }));
            }
            LlmMessage::Assistant {
                text, tool_calls, ..
            } => {
                if !text.is_empty() {
                    input_items.push(json!({
                        "type": "message",
                        "role": "assistant",
                        "content": [{ "type": "output_text", "text": text }]
                    }));
                }
                for tc in tool_calls {
                    input_items.push(json!({
                        "type": "function_call",
                        "call_id": tc.id,
                        "name": tc.name,
                        "arguments": serde_json::to_string(&tc.arguments).unwrap_or_else(|_| "{}".to_string())
                    }));
                }
            }
            LlmMessage::ToolResult {
                tool_call_id,
                content,
                ..
            } => {
                input_items.push(json!({
                    "type": "function_call_output",
                    "call_id": tool_call_id,
                    "output": content
                }));
            }
        }
    }

    let mut body = json!({
        "model": req.model,
        "instructions": req.system_prompt,
        "input": input_items,
        "stream": true,
        "max_output_tokens": req.max_tokens
    });

    if !req.tools.is_empty() {
        let tools: Vec<Value> = req
            .tools
            .iter()
            .map(|t| {
                json!({
                    "type": "function",
                    "name": t.name,
                    "description": t.description,
                    "parameters": t.parameters
                })
            })
            .collect();
        body["tools"] = Value::Array(tools);
    }

    if let Some(effort) = req.thinking.openai_effort_for_model(&req.model) {
        body["reasoning"] = json!({ "effort": effort, "summary": "auto" });
    }

    let resp = send_request(http, provider, api_key, &url, &body, &mut cancel_rx).await?;
    let mut stream = resp.bytes_stream();
    let mut buf = String::new();
    let mut calls_by_item: BTreeMap<String, (String, String, String)> = BTreeMap::new();
    let mut emitted_ids = std::collections::HashSet::new();
    let mut saw_completed = false;
    let mut saw_output = false;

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
            let etype = val.get("type").and_then(Value::as_str).unwrap_or("");
            match etype {
                "response.output_text.delta" => {
                    if val.get("sub2api_placeholder").and_then(Value::as_bool) == Some(true) {
                        continue;
                    }
                    if let Some(d) = val.get("delta").and_then(Value::as_str) {
                        if !d.is_empty() {
                            saw_output = true;
                            let _ = tx.send(StreamEvent::TextDelta(d.to_string())).await;
                        }
                    }
                }
                "response.reasoning_summary_text.delta" | "response.reasoning_text.delta" => {
                    if let Some(d) = val.get("delta").and_then(Value::as_str) {
                        if !d.is_empty() {
                            saw_output = true;
                            let _ = tx.send(StreamEvent::ThoughtDelta(d.to_string())).await;
                        }
                    }
                }
                "response.output_item.added" => {
                    if let Some(item) = val.get("item") {
                        if item.get("type").and_then(Value::as_str) == Some("function_call") {
                            let item_id = item
                                .get("id")
                                .and_then(Value::as_str)
                                .unwrap_or("")
                                .to_string();
                            let call_id = item
                                .get("call_id")
                                .and_then(Value::as_str)
                                .unwrap_or(&item_id)
                                .to_string();
                            let name = item
                                .get("name")
                                .and_then(Value::as_str)
                                .unwrap_or("")
                                .to_string();
                            let args = item
                                .get("arguments")
                                .and_then(Value::as_str)
                                .unwrap_or("")
                                .to_string();
                            if !item_id.is_empty() {
                                calls_by_item.insert(item_id, (call_id, name, args));
                            }
                        }
                    }
                }
                "response.function_call_arguments.delta" => {
                    if let Some(item_id) = val.get("item_id").and_then(Value::as_str) {
                        if let Some(delta) = val.get("delta").and_then(Value::as_str) {
                            if let Some(entry) = calls_by_item.get_mut(item_id) {
                                entry.2.push_str(delta);
                            }
                        }
                    }
                }
                "response.output_item.done" => {
                    if let Some(item) = val.get("item") {
                        if item.get("type").and_then(Value::as_str) == Some("function_call") {
                            let call_id = item
                                .get("call_id")
                                .or_else(|| item.get("id"))
                                .and_then(Value::as_str)
                                .unwrap_or("")
                                .to_string();
                            let name = item
                                .get("name")
                                .and_then(Value::as_str)
                                .unwrap_or("")
                                .to_string();
                            let args_str = item
                                .get("arguments")
                                .and_then(Value::as_str)
                                .unwrap_or("{}");
                            if !name.is_empty() && emitted_ids.insert(call_id.clone()) {
                                let arguments = serde_json::from_str(args_str).unwrap_or_else(|_| json!({}));
                                let _ = tx
                                    .send(StreamEvent::ToolCall(LlmToolCall {
                                        id: if call_id.is_empty() {
                                            format!("call_{}", &uuid::Uuid::new_v4().to_string()[..12])
                                        } else {
                                            call_id
                                        },
                                        name,
                                        arguments,
                                        thought_signature: None,
                                    }))
                                    .await;
                            }
                        }
                    }
                }
                "response.completed" => {
                    saw_completed = true;
                    if let Some(usage) = val.get("response").and_then(|r| r.get("usage")) {
                        let input = usage.get("input_tokens").and_then(Value::as_u64).unwrap_or(0);
                        let output = usage.get("output_tokens").and_then(Value::as_u64).unwrap_or(0);
                        let cache = usage
                            .get("input_tokens_details")
                            .and_then(|d| d.get("cached_tokens"))
                            .and_then(Value::as_u64)
                            .unwrap_or(0);
                        let _ = tx
                            .send(StreamEvent::Usage(TokenUsage {
                                input_tokens: input,
                                output_tokens: output,
                                cache_read_tokens: cache,
                            }))
                            .await;
                    }
                }
                "error" | "response.failed" => {
                    if saw_completed {
                        continue;
                    }
                    let extracted = val
                        .get("error")
                        .and_then(|e| e.get("message").or_else(|| e.as_str().map(|_| e)))
                        .or_else(|| val.get("response").and_then(|r| r.get("error")).and_then(|e| e.get("message")))
                        .or_else(|| val.get("message"))
                        .and_then(Value::as_str)
                        .map(str::trim)
                        .filter(|s| !s.is_empty());
                    if extracted.is_none() && saw_output {
                        // Some proxies emit a bare error sentinel after finishing text output
                        continue;
                    }
                    let msg = extracted.unwrap_or("Responses API error");
                    return Err(LlmError::Transient(msg.to_string()));
                }
                _ => {}
            }
        }
    }

    for (_, (call_id, name, args_str)) in calls_by_item {
        if !name.is_empty() && emitted_ids.insert(call_id.clone()) {
            let arguments = serde_json::from_str(&args_str).unwrap_or_else(|_| json!({}));
            let _ = tx
                .send(StreamEvent::ToolCall(LlmToolCall {
                    id: call_id,
                    name,
                    arguments,
                    thought_signature: None,
                }))
                .await;
        }
    }

    let _ = tx
        .send(StreamEvent::Done {
            stop_reason: "stop".to_string(),
        })
        .await;
    Ok(())
}

async fn send_request(
    http: &Client,
    provider: &CustomProvider,
    api_key: &str,
    url: &str,
    body: &Value,
    cancel_rx: &mut watch::Receiver<bool>,
) -> Result<reqwest::Response, LlmError> {
    if *cancel_rx.borrow() {
        return Err(LlmError::Cancelled);
    }
    let req_builder = provider
        .authorize_with_key(http.post(url), api_key)
        .header("Accept", "text/event-stream")
        .json(body);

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
    Ok(resp)
}
