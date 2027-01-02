//! Context compaction: condenses older turns into a structured handoff summary
//! written by the session model, with an extractive fallback.

use crate::engine::db::{EngineDb, NativeSessionRecord};
use crate::engine::history::{after_mark, build_llm_messages, drain_older, extractive_summary, without_compact_exchanges};
use crate::engine::llm::router::stream_with_resilience;
use crate::engine::llm::{LlmContentPart, LlmError, LlmMessage, LlmRequest, ThinkingLevel};
use crate::providers::ProvidersStore;
use crate::types::{ChatMessage, ToolCallState};
use reqwest::Client;
use std::collections::HashMap;
use std::time::Duration;
use tokio::sync::watch;

const SUMMARY_MAX_TOKENS: u32 = 4096;
const SUMMARY_STALL: Duration = Duration::from_secs(90);
const MAX_INPUT_CHARS: usize = 120_000;

const SYSTEM_PROMPT: &str = "You write handoff notes so that work can continue after older \
conversation is removed from context. Do not answer the conversation or call tools.\n\
Use these headings: Goal, User constraints, Decisions, Done, In progress, Next steps, \
Files and commands.\n\
Keep exact paths, identifiers, error messages and commit state. Merge the previous notes \
with the new conversation; newer facts win. Write short bullets in the user's language.";

/// Activity card shown in chat while (and after) context is compacted.
pub fn compaction_card(id: &str, status: &str, title: &str, summary: &str) -> ToolCallState {
    ToolCallState {
        tool_call_id: id.to_string(),
        name: "compact".to_string(),
        title: title.to_string(),
        status: status.to_string(),
        kind: "compaction".to_string(),
        raw_input: String::new(),
        raw_output: summary.to_string(),
    }
}

pub struct Summarizer<'a> {
    pub http: &'a Client,
    pub store: &'a ProvidersStore,
    pub model_ref: &'a str,
    pub cancel_rx: watch::Receiver<bool>,
}

impl Summarizer<'_> {
    async fn summarize(&self, previous: &str, dropped: Vec<LlmMessage>) -> Result<String, String> {
        let previous = previous.trim();
        let req = LlmRequest {
            model: self.model_ref.to_string(),
            system_prompt: SYSTEM_PROMPT.to_string(),
            messages: vec![LlmMessage::User {
                parts: vec![LlmContentPart::Text(format!(
                    "## Previous notes\n{previous}\n\n## Conversation to fold in\n{}",
                    render(&dropped)
                ))],
            }],
            tools: Vec::new(),
            thinking: ThinkingLevel::Low,
            max_tokens: SUMMARY_MAX_TOKENS,
        };
        let result = stream_with_resilience(
            self.http,
            self.store,
            self.model_ref,
            &req,
            SUMMARY_STALL,
            self.cancel_rx.clone(),
            |_| {},
        )
        .await;
        match result {
            Ok(outcome) if !outcome.text.trim().is_empty() => Ok(outcome.text.trim().to_string()),
            Err(LlmError::Cancelled) => Err("Cancelled".to_string()),
            Ok(_) => Ok(extractive_summary(previous, dropped)),
            Err(err) => {
                tracing::warn!("Model summary failed: {}", err.message());
                Ok(extractive_summary(previous, dropped))
            }
        }
    }

    /// Mid-turn compaction of the in-memory history.
    pub async fn compact_history(
        &self,
        previous: &str,
        history: &mut Vec<LlmMessage>,
    ) -> Result<String, String> {
        let dropped = drain_older(history)?;
        if dropped.is_empty() {
            return Ok(previous.to_string());
        }
        self.summarize(previous, dropped).await
    }

    /// Durable compaction at a turn boundary: summarizes older chat turns and
    /// records where replay must start from now on. Visible chat is untouched.
    pub async fn compact_session(
        &self,
        db: &EngineDb,
        session: &mut NativeSessionRecord,
        ui_msgs: &[ChatMessage],
        transcripts: &HashMap<String, Vec<LlmMessage>>,
        keep_tokens: u64,
    ) -> Result<bool, String> {
        let mark = db.load_compaction_mark(&session.id)?;
        let active = without_compact_exchanges(after_mark(ui_msgs, mark.as_deref()));
        let Some(cut) = choose_cut(&active, transcripts, keep_tokens) else {
            return Ok(false);
        };
        let dropped = build_llm_messages(&active[..cut], transcripts);
        session.summary = self.summarize(&session.summary, dropped).await?;
        session.updated_at = chrono::Utc::now().timestamp_millis();
        db.update_session_progress(session)?;
        db.save_compaction_mark(&session.id, &active[cut - 1].id)?;
        Ok(true)
    }
}

/// Index of the first chat message to keep verbatim. Always a user message, so
/// a turn is never split; the latest user message is kept even if oversized.
fn choose_cut(
    msgs: &[ChatMessage],
    transcripts: &HashMap<String, Vec<LlmMessage>>,
    keep_tokens: u64,
) -> Option<usize> {
    let starts: Vec<usize> = (1..msgs.len()).filter(|&i| msgs[i].role == "USER").collect();
    starts
        .iter()
        .copied()
        .find(|&i| {
            let tail = build_llm_messages(&msgs[i..], transcripts);
            (render_len(&tail) / 4) as u64 <= keep_tokens
        })
        .or_else(|| starts.last().copied())
}

fn render_len(messages: &[LlmMessage]) -> usize {
    messages
        .iter()
        .map(|m| match m {
            LlmMessage::User { parts } => parts
                .iter()
                .map(|p| match p {
                    LlmContentPart::Text(t) => t.len(),
                    _ => 4000,
                })
                .sum(),
            LlmMessage::Assistant { text, tool_calls, .. } => {
                text.len() + tool_calls.iter().map(|c| c.arguments.to_string().len()).sum::<usize>()
            }
            LlmMessage::ToolResult { content, .. } => content.len(),
        })
        .sum()
}

/// Keeps the head and tail of long text; errors usually sit at the end.
pub(crate) fn clip(text: &str, max: usize) -> String {
    let total = text.chars().count();
    if total <= max {
        return text.to_string();
    }
    let head: String = text.chars().take(max / 2).collect();
    let tail: String = text.chars().skip(total - max / 2).collect();
    format!("{head}\n[...]\n{tail}")
}

/// Plain-text transcript for the summarizer, newest content taking priority.
fn render(messages: &[LlmMessage]) -> String {
    let mut lines = Vec::new();
    for msg in messages {
        match msg {
            LlmMessage::User { parts } => {
                for part in parts {
                    if let LlmContentPart::Text(t) = part {
                        lines.push(format!("User: {}", clip(t, 4000)));
                    }
                }
            }
            LlmMessage::Assistant { text, tool_calls, .. } => {
                if !text.trim().is_empty() {
                    lines.push(format!("Assistant: {}", clip(text, 2000)));
                }
                for call in tool_calls {
                    lines.push(format!("Tool call {}: {}", call.name, clip(&call.arguments.to_string(), 400)));
                }
            }
            LlmMessage::ToolResult { tool_name, content, is_error, .. } => {
                let state = if *is_error { "failed" } else { "ok" };
                lines.push(format!("Result of {tool_name} ({state}): {}", clip(content, 1200)));
            }
        }
    }
    let mut total = 0;
    let mut first = lines.len();
    while first > 0 && total + lines[first - 1].len() <= MAX_INPUT_CHARS {
        first -= 1;
        total += lines[first].len();
    }
    lines[first..].join("\n")
}
