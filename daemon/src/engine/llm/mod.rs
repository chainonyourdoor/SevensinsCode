//! Unified multi-provider streaming LLM contracts and adapters.

pub mod agy_ccpa;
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
    Max,
}

impl ThinkingLevel {
    pub fn from_str(raw: &str) -> Self {
        match raw.trim().to_ascii_lowercase().as_str() {
            "off" | "none" | "0" => Self::Off,
            "low" | "minimal" => Self::Low,
            "high" => Self::High,
            "xhigh" | "very_high" => Self::XHigh,
            "max" => Self::Max,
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
            Self::Max => "max",
        }
    }

    pub fn anthropic_budget_tokens(self) -> Option<u32> {
        match self {
            Self::Off => None,
            Self::Low => Some(2_048),
            Self::Medium => Some(6_144),
            Self::High => Some(16_384),
            Self::XHigh => Some(24_576),
            Self::Max => Some(32_768),
        }
    }

    pub fn openai_effort_for_model(self, model: &str) -> Option<&'static str> {
        let lower = model.to_ascii_lowercase();
        match self {
            Self::Off => None,
            Self::Low => Some("low"),
            Self::Medium => Some("medium"),
            Self::High => Some("high"),
            Self::XHigh | Self::Max => {
                if lower.contains("gpt-6")
                    || lower.contains("astra")
                    || lower.contains("gpt-5.2")
                    || lower.contains("gpt-5.3")
                    || lower.contains("gpt-5.4")
                    || lower.contains("gpt-5-pro")
                    || lower.contains("codex")
                    || lower.contains("o3")
                    || lower.contains("o4")
                {
                    Some("xhigh")
                } else {
                    Some("high")
                }
            }
        }
    }
}

/// Returns the supported `(value, label, description)` thinking effort options for a specific model.
pub fn thinking_options_for_model(
    model_ref: &str,
    api_mode: Option<crate::providers::ApiMode>,
) -> Vec<(&'static str, &'static str, &'static str)> {
    use crate::providers::ApiMode;

    let raw_model = model_ref
        .rsplit_once('/')
        .map(|(_, m)| m)
        .unwrap_or(model_ref)
        .trim()
        .to_ascii_lowercase();

    const OPT_OFF: (&str, &str, &str) = ("off", "Off", "Direct answer without reasoning budget");
    const OPT_LOW: (&str, &str, &str) = ("low", "Low", "Light reasoning for fast tasks");
    const OPT_MED: (&str, &str, &str) = ("medium", "Medium", "Balanced reasoning depth");
    const OPT_HIGH: (&str, &str, &str) = ("high", "High", "Deep reasoning for complex engineering");
    const OPT_XHIGH: (&str, &str, &str) = ("xhigh", "XHigh", "Extended high reasoning effort");
    const OPT_MAX: (&str, &str, &str) = ("max", "Max", "Maximum reasoning budget");

    if raw_model.is_empty() {
        return vec![OPT_OFF, OPT_LOW, OPT_MED, OPT_HIGH];
    }

    // Clearly non-reasoning legacy/fast models
    let is_non_reasoning = (raw_model.contains("gpt-4o") && !raw_model.contains("o1") && !raw_model.contains("o3"))
        || raw_model.contains("gpt-4.1")
        || raw_model.contains("gpt-4-turbo")
        || raw_model.contains("gpt-3.5")
        || raw_model.contains("claude-3-haiku")
        || raw_model.contains("claude-3-5-haiku")
        || raw_model.contains("claude-3-opus")
        || raw_model.contains("claude-3-sonnet")
        || raw_model.contains("gemini-1.5")
        || (raw_model.contains("gemini-2.0") && !raw_model.contains("thinking"))
        || raw_model.contains("flash-lite");
    if is_non_reasoning {
        return vec![OPT_OFF];
    }

    // Anthropic Claude 3.7 / 4 / 4.5 / 4.6 / 4.7 / 5 / Opus / Sonnet / Fable / Haiku 4.5+
    if raw_model.contains("claude")
        || raw_model.contains("opus")
        || raw_model.contains("sonnet")
        || raw_model.contains("fable")
        || api_mode == Some(ApiMode::AnthropicCompatible)
    {
        if raw_model.contains("opus-4-6")
            || raw_model.contains("opus-4.6")
            || raw_model.contains("opus-4-7")
            || raw_model.contains("opus-4.7")
            || raw_model.contains("opus-4-8")
            || raw_model.contains("opus-5")
            || raw_model.contains("sonnet-4-6")
            || raw_model.contains("sonnet-5")
            || raw_model.contains("fable")
            || raw_model.contains("opus")
        {
            return vec![OPT_OFF, OPT_LOW, OPT_MED, OPT_HIGH, OPT_MAX];
        }
        return vec![OPT_OFF, OPT_LOW, OPT_MED, OPT_HIGH];
    }

    // OpenAI GPT-6 / Astra / GPT-5.2+ / Codex / o3 / o4 -> supports xhigh
    if raw_model.contains("gpt-6")
        || raw_model.contains("astra")
        || raw_model.contains("gpt-5.2")
        || raw_model.contains("gpt-5.3")
        || raw_model.contains("gpt-5.4")
        || raw_model.contains("gpt-5-pro")
        || raw_model.contains("codex")
        || raw_model.contains("o3")
        || raw_model.contains("o4")
    {
        return vec![OPT_OFF, OPT_LOW, OPT_MED, OPT_HIGH, OPT_XHIGH];
    }

    // Gemini 2.5 / 3 / 3.5 / 4 / Neon / Helium / Hydrogen / Carbon
    if raw_model.contains("neon") || raw_model.contains("helium") || raw_model.contains("hydrogen") {
        return vec![OPT_LOW, OPT_MED, OPT_HIGH, OPT_XHIGH];
    }
    if raw_model.contains("carbon") {
        return vec![OPT_LOW, OPT_MED, OPT_HIGH];
    }
    if raw_model.contains("gemini-3")
        || raw_model.contains("gemini-4")
        || raw_model.contains("gemini-2.5")
        || api_mode == Some(ApiMode::GeminiCompatible)
    {
        if raw_model.contains("pro") || raw_model.contains("3.5") || raw_model.contains("ultra") {
            return vec![OPT_OFF, OPT_LOW, OPT_MED, OPT_HIGH, OPT_MAX];
        }
        return vec![OPT_OFF, OPT_LOW, OPT_MED, OPT_HIGH];
    }

    // OpenAI GPT-5 / o1 / DeepSeek / Qwen3 / QwQ / Kimi / GLM / MiMo / Nemotron / Big-Pickle / generic reasoning
    vec![OPT_OFF, OPT_LOW, OPT_MED, OPT_HIGH]
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub enum LlmContentPart {
    Text(String),
    ImageBase64 { mime_type: String, data: String },
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct LlmToolCall {
    pub id: String,
    pub name: String,
    pub arguments: Value,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub thought_signature: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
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
    if m.contains("gemini-4")
        || m.contains("gemini-3")
        || m.contains("gemini-2")
        || m.contains("gemini-1.5")
        || m.contains("neon")
        || m.contains("helium")
        || m.contains("hydrogen")
        || m.contains("carbon")
        || m.contains("argon")
    {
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

#[cfg(test)]
mod tests {
    use super::*;
    use crate::providers::ApiMode;

    #[test]
    fn dynamic_thinking_options_match_model_capabilities() {
        let opus: Vec<&str> = thinking_options_for_model("anthropic/claude-opus-4-6", Some(ApiMode::AnthropicCompatible))
            .into_iter()
            .map(|(v, _, _)| v)
            .collect();
        assert_eq!(opus, vec!["off", "low", "medium", "high", "max"]);

        let gpt54: Vec<&str> = thinking_options_for_model("openai/gpt-5.4", Some(ApiMode::OpenaiResponses))
            .into_iter()
            .map(|(v, _, _)| v)
            .collect();
        assert_eq!(gpt54, vec!["off", "low", "medium", "high", "xhigh"]);

        let astra: Vec<&str> = thinking_options_for_model("xingchiapi/gpt-6.3-astra", Some(ApiMode::OpenaiResponses))
            .into_iter()
            .map(|(v, _, _)| v)
            .collect();
        assert_eq!(astra, vec!["off", "low", "medium", "high", "xhigh"]);

        let gpt4o: Vec<&str> = thinking_options_for_model("openai/gpt-4o", Some(ApiMode::OpenaiCompatible))
            .into_iter()
            .map(|(v, _, _)| v)
            .collect();
        assert_eq!(gpt4o, vec!["off"]);

        let inf: Vec<&str> = thinking_options_for_model("opencode-infinite/big-pickle", Some(ApiMode::OpenaiCompatible))
            .into_iter()
            .map(|(v, _, _)| v)
            .collect();
        assert_eq!(inf, vec!["off", "low", "medium", "high"]);
    }
}
