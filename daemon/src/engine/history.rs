//! LLM conversation history: replay of persisted turns (including tool calls
//! and results), stale-output shrinking and extractive compaction.

use crate::engine::llm::{LlmContentPart, LlmMessage};
use crate::engine::runner::build_user_parts;
use crate::engine::summarize::clip;
use crate::types::ChatMessage;
use std::collections::HashMap;

const KEEP_TAIL: usize = 4;
const MAX_SUMMARY_BYTES: usize = 8000;
const COMPACTED_MARKER: &str = "[Earlier conversation was compacted into the session summary.]";

/// Working history of one agent turn. `turn` is the unshrunk, uncompacted
/// record of what this turn produced, persisted for replay in later turns.
pub struct Transcript {
    pub history: Vec<LlmMessage>,
    pub turn: Vec<LlmMessage>,
}

impl Transcript {
    pub fn new(history: Vec<LlmMessage>) -> Self {
        Self { history, turn: Vec::new() }
    }

    pub fn push(&mut self, msg: LlmMessage) {
        self.turn.push(msg.clone());
        self.history.push(msg);
    }

    pub fn has_tool_activity(&self) -> bool {
        self.turn
            .iter()
            .any(|m| matches!(m, LlmMessage::ToolResult { .. }))
            || self.turn.iter().any(
                |m| matches!(m, LlmMessage::Assistant { tool_calls, .. } if !tool_calls.is_empty()),
            )
    }
}

/// `/compact` and its status reply are UI feedback, not conversation.
pub fn without_compact_exchanges(msgs: &[ChatMessage]) -> Vec<ChatMessage> {
    let mut skip = false;
    msgs.iter()
        .filter(|m| {
            if m.role == "USER" {
                skip = m.text.split_whitespace().next() == Some("/compact");
            }
            !skip
        })
        .cloned()
        .collect()
}

/// Rebuilds history from visible chat messages. Assistant turns with a stored
/// transcript are replayed verbatim; the rest fall back to compact tool notes.
pub fn build_llm_messages(
    ui_msgs: &[ChatMessage],
    transcripts: &HashMap<String, Vec<LlmMessage>>,
) -> Vec<LlmMessage> {
    let mut out = Vec::new();
    let msgs = without_compact_exchanges(ui_msgs);
    let latest_user = msgs.iter().rposition(|m| m.role == "USER");
    for (index, msg) in msgs.iter().enumerate() {
        if msg.role == "USER" {
            let mut parts = build_user_parts(&msg.text, &msg.attachments);
            // Only the newest message carries pixels. Older ones keep the text
            // note with the file path, so images are not re-sent every turn.
            if Some(index) != latest_user {
                parts.retain(|p| !matches!(p, LlmContentPart::ImageBase64 { .. }));
            }
            out.push(LlmMessage::User { parts });
        } else if msg.role == "ASSISTANT" {
            if let Some(turn) = transcripts.get(&msg.id) {
                out.extend(repair_tool_pairs(turn));
                continue;
            }
            let mut summary = msg.text.clone();
            if !msg.tools.is_empty() {
                let tool_notes: Vec<String> = msg
                    .tools
                    .iter()
                    .filter(|t| t.kind != "compaction")
                    .map(|t| match t.kind.as_str() {
                        // Command reports are the reply itself.
                        "report" => t.raw_output.clone(),
                        // No stored transcript (external agents): keep what the card holds.
                        _ => {
                            let note = format!("[tool {} ({}): {}]", t.name, t.status, t.title);
                            if t.raw_output.trim().is_empty() {
                                note
                            } else {
                                format!("{note}\n{}", clip(&t.raw_output, 1500))
                            }
                        }
                    })
                    .collect();
                if summary.is_empty() {
                    summary = tool_notes.join("\n");
                } else {
                    summary = format!("{}\n\n{summary}", tool_notes.join("\n"));
                }
            }
            if !summary.trim().is_empty() {
                out.push(LlmMessage::Assistant {
                    text: summary,
                    thought: String::new(),
                    tool_calls: Vec::new(),
                });
            }
        }
    }
    out
}

/// Providers require every tool call to be followed by its result. A cancelled
/// or crashed turn can leave gaps, so fill them and drop orphan results.
fn repair_tool_pairs(turn: &[LlmMessage]) -> Vec<LlmMessage> {
    let mut out = Vec::new();
    let mut idx = 0;
    while idx < turn.len() {
        let msg = &turn[idx];
        idx += 1;
        match msg {
            LlmMessage::ToolResult { .. } => {}
            LlmMessage::User { .. } => out.push(msg.clone()),
            LlmMessage::Assistant { text, tool_calls, .. } => {
                if text.trim().is_empty() && tool_calls.is_empty() {
                    continue;
                }
                out.push(msg.clone());
                let mut results: HashMap<&str, &LlmMessage> = HashMap::new();
                while let Some(next @ LlmMessage::ToolResult { tool_call_id, .. }) = turn.get(idx) {
                    results.insert(tool_call_id.as_str(), next);
                    idx += 1;
                }
                for call in tool_calls {
                    out.push(match results.get(call.id.as_str()) {
                        Some(result) => (*result).clone(),
                        None => LlmMessage::ToolResult {
                            tool_call_id: call.id.clone(),
                            tool_name: call.name.clone(),
                            content: "Tool call was interrupted before returning a result.".to_string(),
                            is_error: true,
                        },
                    });
                }
            }
        }
    }
    out
}

pub fn shrink_stale_tool_results(messages: &mut [LlmMessage], keep_recent: usize) {
    if messages.len() <= keep_recent {
        return;
    }
    let cutoff = messages.len() - keep_recent;
    for msg in &mut messages[..cutoff] {
        if let LlmMessage::ToolResult {
            tool_call_id,
            tool_name,
            content,
            ..
        } = msg
        {
            if content.len() > 600 {
                let preview: String = content.chars().take(280).collect();
                *content = format!(
                    "{preview}...\n[Compacted stale output of {tool_name} ({} chars). Call read_tool_output with tool_call_id='{tool_call_id}' if needed.]",
                    content.len()
                );
            }
        }
    }
}

/// Chat messages still replayed verbatim, i.e. those after the compaction mark.
pub fn after_mark<'a>(ui_msgs: &'a [ChatMessage], mark: Option<&str>) -> &'a [ChatMessage] {
    match mark.and_then(|id| ui_msgs.iter().position(|m| m.id == id)) {
        Some(pos) => &ui_msgs[pos + 1..],
        None => ui_msgs,
    }
}

/// Removes and returns all but the most recent history.
pub fn drain_older(history: &mut Vec<LlmMessage>) -> Result<Vec<LlmMessage>, String> {
    if history.len() <= KEEP_TAIL {
        return Ok(Vec::new());
    }
    // Never separate a tool result from the call that produced it.
    let mut split = history.len() - KEEP_TAIL;
    while split > 0 && matches!(history[split], LlmMessage::ToolResult { .. }) {
        split -= 1;
    }
    if split == 0 {
        return Err("Nothing can be compacted safely".to_string());
    }
    let dropped: Vec<LlmMessage> = history.drain(0..split).collect();
    if matches!(history.first(), Some(LlmMessage::Assistant { .. })) {
        history.insert(
            0,
            LlmMessage::User {
                parts: vec![LlmContentPart::Text(COMPACTED_MARKER.to_string())],
            },
        );
    }
    Ok(dropped)
}

/// Fallback when no model summary is available.
pub fn extractive_summary(existing_summary: &str, dropped: Vec<LlmMessage>) -> String {
    let existing = existing_summary.trim();
    let mut bullets = Vec::new();
    if !existing.is_empty() {
        bullets.push(existing.to_string());
    }
    for msg in dropped {
        let bullet = match msg {
            LlmMessage::User { parts } => {
                let text = parts
                    .iter()
                    .filter_map(|p| match p {
                        LlmContentPart::Text(t) => Some(t.as_str()),
                        _ => None,
                    })
                    .collect::<Vec<_>>()
                    .join(" ");
                let short: String = text.trim().chars().take(220).collect();
                (!short.is_empty() && short != COMPACTED_MARKER).then(|| format!("- User: {short}"))
            }
            LlmMessage::Assistant { text, tool_calls, .. } => {
                let short: String = text.trim().chars().take(220).collect();
                if !short.is_empty() {
                    Some(format!("- Assistant: {short}"))
                } else if !tool_calls.is_empty() {
                    let names: Vec<&str> = tool_calls.iter().map(|t| t.name.as_str()).collect();
                    Some(format!("- Assistant ran tools: {}", names.join(", ")))
                } else {
                    None
                }
            }
            LlmMessage::ToolResult { .. } => None,
        };
        // Mid-turn compaction can see a message twice; do not repeat it.
        if let Some(b) = bullet.filter(|b| !existing.contains(b.as_str())) {
            bullets.push(b);
        }
    }
    let mut joined = bullets.join("\n");
    if joined.len() > MAX_SUMMARY_BYTES {
        let mut boundary = joined.len() - MAX_SUMMARY_BYTES;
        while boundary < joined.len() && !joined.is_char_boundary(boundary) {
            boundary += 1;
        }
        joined = joined[boundary..].to_string();
    }
    joined
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::engine::llm::LlmToolCall;
    use serde_json::json;

    fn user(text: &str) -> LlmMessage {
        LlmMessage::User { parts: vec![LlmContentPart::Text(text.to_string())] }
    }

    fn calls(ids: &[&str]) -> LlmMessage {
        LlmMessage::Assistant {
            text: String::new(),
            thought: String::new(),
            tool_calls: ids
                .iter()
                .map(|id| LlmToolCall { id: id.to_string(), name: "read_file".into(), arguments: json!({}) })
                .collect(),
        }
    }

    fn result(id: &str) -> LlmMessage {
        LlmMessage::ToolResult {
            tool_call_id: id.to_string(),
            tool_name: "read_file".into(),
            content: "ok".into(),
            is_error: false,
        }
    }

    #[test]
    fn repair_fills_missing_results_and_drops_orphans() {
        let fixed = repair_tool_pairs(&[result("x"), calls(&["a", "b"]), result("a")]);
        assert_eq!(fixed.len(), 3);
        assert!(matches!(&fixed[2], LlmMessage::ToolResult { tool_call_id, is_error: true, .. } if tool_call_id == "b"));
    }

    #[test]
    fn compaction_keeps_tool_results_with_their_call() {
        let mut history = vec![
            user("one"),
            user("two"),
            calls(&["a", "b", "c", "d"]),
            result("a"),
            result("b"),
            result("c"),
            result("d"),
        ];
        drain_older(&mut history).unwrap();
        assert!(matches!(history[0], LlmMessage::User { .. }));
        assert!(matches!(&history[1], LlmMessage::Assistant { tool_calls, .. } if tool_calls.len() == 4));
        assert_eq!(history.len(), 6);
    }
}
