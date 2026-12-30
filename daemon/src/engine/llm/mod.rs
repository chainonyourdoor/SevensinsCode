//! Unified multi-provider streaming LLM contracts and adapters.

pub mod anthropic;
pub mod gemini;
pub mod openai;
pub mod router;

use serde::{Deserialize, Serialize};
use serde_json::Value;

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "lowercase")]
pub enum ThinkingLevel {
    Off,
    Low,
    Medium,
    High,
    XHigh,
}

impl ThinkingLevel {
    pub fn from_str(raw: &str) -> Self {
        match raw.trim().to_ascii_lowercase().as_str() {
            "off" | "none" | "0" => Self::Off,
            "low" | "minimal" => Self::Low,
            "high" => Self::High,
            "xhigh" | "max" | "very_high" => Self::XHigh,
            _ => Self::Medium,
        }
    }

    pub fn as_str(self) -> &'static str {
        match self {
            Self::Off => "off",
            Self::Low => "low",
            Self::Medium => "medium",
            Self::High => "high",
            Self::XHigh => "xhigh",
        }
    }

    pub fn anthropic_budget_tokens(self) -> Option<u32> {
        match self {
            Self::Off => None,
            Self::Low => Some(2_048),
            Self::Medium => Some(6_144),
            Self::High => Some(16_384),
            Self::XHigh => Some(32_768),
        }
    }

    pub fn openai_effort(self) -> Option<&'static str> {
        match self {
            Self::Off => None,
            Self::Low => Some("low"),
            Self::Medium => Some("medium"),
            Self::High => Some("high"),
            Self::XHigh => Some("high"),
        }
    }
}

#[derive(Debug, Clone)]
pub enum LlmContentPart {
    Text(String),
    ImageBase64 { mime_type: String, data: String },
}

#[derive(Debug, Clone)]
pub struct LlmToolCall {
    pub id: String,
    pub name: String,
    pub arguments: Value,
}

#[derive(Debug, Clone)]
pub enum LlmMessage {
    User {
        parts: Vec<LlmContentPart>,
    },
    Assistant {
        text: String,
        thought: String,
        tool_calls: Vec<LlmToolCall>,
    },
    ToolResult {
        tool_call_id: String,
        tool_name: String,
        content: String,
        is_error: bool,
    },
}

#[derive(Debug, Clone)]
pub struct LlmToolDef {
    pub name: String,
    pub description: String,
    pub parameters: Value,
}

#[derive(Debug, Clone)]
pub struct LlmRequest {
    pub model: String,
    pub system_prompt: String,
    pub messages: Vec<LlmMessage>,
    pub tools: Vec<LlmToolDef>,
    pub thinking: ThinkingLevel,
    pub max_tokens: u32,
}

#[derive(Debug, Clone, Default)]
pub struct TokenUsage {
    pub input_tokens: u64,
    pub output_tokens: u64,
    pub cache_read_tokens: u64,
}

#[derive(Debug, Clone)]
pub enum StreamEvent {
    TextDelta(String),
    ThoughtDelta(String),
    ToolCall(LlmToolCall),
    Usage(TokenUsage),
    Done {
        #[allow(dead_code)]
        stop_reason: String,
    },
}

#[derive(Debug, Clone)]
pub enum LlmError {
    RateLimit {
        message: String,
        retry_after_secs: Option<u64>,
    },
    QuotaExhausted(String),
    Auth(String),
    ContextTooLong {
        message: String,
        limit_hint: Option<u64>,
    },
    Transient(String),
    Cancelled,
    Fatal(String),
}

impl LlmError {
    pub fn message(&self) -> String {
        match self {
            Self::RateLimit { message, .. }
            | Self::QuotaExhausted(message)
            | Self::Auth(message)
            | Self::ContextTooLong { message, .. }
            | Self::Transient(message)
            | Self::Fatal(message) => message.clone(),
            Self::Cancelled => "Request cancelled".to_string(),
        }
    }

    pub fn can_rotate_key(&self) -> bool {
        matches!(
            self,
            Self::RateLimit { .. } | Self::QuotaExhausted(_) | Self::Auth(_)
        )
    }

    pub fn can_retry_same_key(&self) -> bool {
        matches!(self, Self::RateLimit { .. } | Self::Transient(_))
    }

    pub fn can_fallback(&self) -> bool {
        matches!(
            self,
            Self::RateLimit { .. }
                | Self::QuotaExhausted(_)
                | Self::Auth(_)
                | Self::Transient(_)
        )
    }
}

/// Classify an HTTP error response from any provider into a structured `LlmError`.
pub fn classify_http_error(
    status: u16,
    body: &str,
    retry_after_secs: Option<u64>,
) -> LlmError {
    let lower = body.to_ascii_lowercase();
    let snippet = extract_error_message(body, status);

    if status == 401 || status == 403 {
        if lower.contains("quota") || lower.contains("billing") || lower.contains("credit") {
            return LlmError::QuotaExhausted(snippet);
        }
        return LlmError::Auth(snippet);
    }
    if status == 402 {
        return LlmError::QuotaExhausted(snippet);
    }
    if status == 429 {
        if lower.contains("insufficient_quota")
            || lower.contains("exceeded your current quota")
            || lower.contains("out of credits")
            || lower.contains("billing")
        {
            return LlmError::QuotaExhausted(snippet);
        }
        return LlmError::RateLimit {
            message: snippet,
            retry_after_secs,
        };
    }
    if status == 400 || status == 413 || status == 422 {
        if lower.contains("context length")
            || lower.contains("maximum context")
            || lower.contains("too many tokens")
            || lower.contains("token limit")
            || lower.contains("prompt is too long")
            || lower.contains("exceeds the maximum number of tokens")
        {
            return LlmError::ContextTooLong {
                message: snippet,
                limit_hint: extract_context_limit_hint(body),
            };
        }
        return LlmError::Fatal(snippet);
    }
    if status == 408 || status == 500 || status == 502 || status == 503 || status == 504 || status == 529 {
        return LlmError::Transient(snippet);
    }
    LlmError::Fatal(snippet)
}

pub fn extract_error_message(body: &str, status: u16) -> String {
    if let Ok(v) = serde_json::from_str::<Value>(body) {
        if let Some(msg) = v
            .get("error")
            .and_then(|e| e.get("message").or(Some(e)))
            .and_then(Value::as_str)
            .or_else(|| v.get("message").and_then(Value::as_str))
            .or_else(|| v.get("detail").and_then(Value::as_str))
        {
            let clean = msg.trim();
            if !clean.is_empty() {
                return format!("HTTP {status}: {}", clean.chars().take(360).collect::<String>());
            }
        }
    }
    let trimmed = body.trim();
    if trimmed.is_empty() {
        format!("HTTP {status}")
    } else {
        format!("HTTP {status}: {}", trimmed.chars().take(320).collect::<String>())
    }
}

fn extract_context_limit_hint(body: &str) -> Option<u64> {
    let re = regex::Regex::new(r"(?i)(?:maximum|max|limit)[^0-9]{0,24}([0-9]{4,7})").ok()?;
    let cap = re.captures(body)?;
    cap.get(1)?.as_str().parse::<u64>().ok()
}

pub fn parse_retry_after(headers: &reqwest::header::HeaderMap) -> Option<u64> {
    headers
        .get("retry-after")
        .and_then(|v| v.to_str().ok())
        .and_then(|s| s.trim().parse::<u64>().ok())
        .map(|s| s.clamp(1, 120))
}

/// Rough token estimate (~4 bytes per token for mixed prose/code).
pub fn estimate_tokens_str(s: &str) -> u64 {
    ((s.len() as u64) + 3) / 4
}

pub fn estimate_context_window(model: &str) -> u64 {
    let m = model.to_ascii_lowercase();
    if m.contains("gemini-2") || m.contains("gemini-3") || m.contains("gemini-1.5") {
        1_000_000
    } else if m.contains("claude") || m.contains("sonnet") || m.contains("opus") || m.contains("haiku") {
        200_000
    } else if m.contains("gpt-5") || m.contains("gpt-4.1") || m.contains("o3") || m.contains("o4") {
        256_000
    } else if m.contains("deepseek") || m.contains("qwen") || m.contains("kimi") || m.contains("glm") {
        128_000
    } else {
        128_000
    }
}
