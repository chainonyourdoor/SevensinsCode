//! Resilient LLM Router: multi-key rotation, retry/backoff, stall timeout,
//! and cross-provider fallback chains.

use super::{
    agy_ccpa, anthropic, gemini, openai, LlmError, LlmRequest, LlmToolCall, StreamEvent, TokenUsage,
};
use crate::providers::{provider_prefix, ApiMode, CustomProvider, ProvidersStore};
use reqwest::Client;
use std::time::{Duration, Instant};
use tokio::sync::{mpsc, watch};

#[derive(Debug, Clone)]
pub struct ResolvedTarget {
    pub provider: CustomProvider,
    pub model: String,
    pub model_ref: String,
}

#[derive(Debug, Clone, Default)]
pub struct StreamTurnOutcome {
    pub provider_id: String,
    pub model_id: String,
    pub text: String,
    pub thought: String,
    pub tool_calls: Vec<LlmToolCall>,
    pub usage: TokenUsage,
    pub duration_ms: u64,
    pub first_token_ms: u64,
    pub switched_note: Option<String>,
}

/// Resolve a `provider_prefix/model` (or bare `model`) against `ProvidersStore`.
pub fn resolve_target(store: &ProvidersStore, model_ref: &str) -> Option<ResolvedTarget> {
    let enabled: Vec<&CustomProvider> = store.providers.iter().filter(|p| p.enabled).collect();
    if enabled.is_empty() {
        return None;
    }

    let trimmed = model_ref.trim();
    if let Some((prefix, model)) = trimmed.split_once('/') {
        let model = model.trim();
        if !model.is_empty() {
            if let Some(p) = enabled
                .iter()
                .find(|p| p.id == prefix || provider_prefix(&p.id) == prefix)
            {
                return Some(ResolvedTarget {
                    provider: (*p).clone(),
                    model: model.to_string(),
                    model_ref: format!("{}/{}", provider_prefix(&p.id), model),
                });
            }
        }
    }

    // Bare model ID: look up provider listing it, or fall back to active/first enabled provider.
    if !trimmed.is_empty() {
        if let Some(p) = enabled.iter().find(|p| {
            p.models.iter().any(|m| m.trim() == trimmed) || p.default_model.trim() == trimmed
        }) {
            return Some(ResolvedTarget {
                provider: (*p).clone(),
                model: trimmed.to_string(),
                model_ref: format!("{}/{}", provider_prefix(&p.id), trimmed),
            });
        }
    }

    let active = store
        .active_provider_id
        .as_deref()
        .and_then(|id| enabled.iter().copied().find(|p| p.id == id))
        .or_else(|| enabled.first().copied())?;

    let model = if !trimmed.is_empty() && !trimmed.contains('/') {
        trimmed.to_string()
    } else if !active.default_model.trim().is_empty() {
        active.default_model.trim().to_string()
    } else if let Some(first) = active.models.iter().find(|m| !m.trim().is_empty()) {
        first.trim().to_string()
    } else {
        return None;
    };

    Some(ResolvedTarget {
        provider: active.clone(),
        model_ref: format!("{}/{}", provider_prefix(&active.id), model),
        model,
    })
}

/// Build an ordered list of targets: primary first, followed by configured fallbacks.
pub fn resolve_fallback_chain(store: &ProvidersStore, primary_ref: &str) -> Vec<ResolvedTarget> {
    let mut chain = Vec::new();
    let mut seen = std::collections::HashSet::new();

    if let Some(primary) = resolve_target(store, primary_ref) {
        seen.insert(primary.model_ref.clone());
        chain.push(primary);
    }
    for fb in &store.fallback_models {
        if let Some(target) = resolve_target(store, fb) {
            if seen.insert(target.model_ref.clone()) {
                chain.push(target);
            }
        }
    }
    chain
}

/// Stream a completion with key rotation, transient retries, stall detection,
/// and cross-provider fallback BEFORE any partial output has been emitted.
pub async fn stream_with_resilience<F>(
    http: &Client,
    store: &ProvidersStore,
    primary_model_ref: &str,
    base_req: &LlmRequest,
    stall_timeout: Duration,
    cancel_rx: watch::Receiver<bool>,
    mut on_event: F,
) -> Result<StreamTurnOutcome, LlmError>
where
    F: FnMut(&StreamEvent) + Send,
{
    let targets = resolve_fallback_chain(store, primary_model_ref);
    if targets.is_empty() {
        return Err(LlmError::Fatal(
            "No enabled API provider with a model configured. Add one in Settings -> Sevensins."
                .to_string(),
        ));
    }

    let mut last_err: Option<LlmError> = None;

    for (target_idx, target) in targets.iter().enumerate() {
        let is_infinite = target.provider.id == crate::infinite::INFINITE_PROVIDER_ID;
        let active_http = if is_infinite {
            let paths = crate::config::DaemonPaths::from_env();
            let _ = crate::infinite::ensure_sidecar_running(&paths, http).await;
            crate::infinite::build_proxied_http_client(&crate::infinite::gate_proxy_url())
                .unwrap_or_else(|_| http.clone())
        } else {
            http.clone()
        };

        let mut keys = target.provider.all_api_keys();
        if keys.is_empty() {
            // Local/keyless endpoints (e.g. Ollama / llama.cpp) may not need a key.
            keys.push(String::new());
        }

        let mut req = base_req.clone();
        req.model = target.model.clone();

        for (key_idx, key) in keys.iter().enumerate() {
            let max_attempts = if is_infinite { 4usize } else { 3usize };
            for attempt in 0..max_attempts {
                if *cancel_rx.borrow() {
                    return Err(LlmError::Cancelled);
                }
                let started = Instant::now();
                let mut first_token_ms: Option<u64> = None;
                let mut emitted_any = false;
                let mut outcome = StreamTurnOutcome {
                    provider_id: target.provider.id.clone(),
                    model_id: target.model.clone(),
                    switched_note: if target_idx > 0 {
                        Some(format!(
                            "Switched to fallback {}/{}",
                            target.provider.name, target.model
                        ))
                    } else if key_idx > 0 {
                        Some(format!(
                            "Rotated to API key #{} on {}",
                            key_idx + 1,
                            target.provider.name
                        ))
                    } else if is_infinite && attempt > 0 {
                        Some(format!("Rotated Infinite exit IP (attempt #{})", attempt + 1))
                    } else {
                        None
                    },
                    ..Default::default()
                };

                let (tx, mut rx) = mpsc::channel::<StreamEvent>(128);
                let http_c = active_http.clone();
                let prov_c = target.provider.clone();
                let key_c = key.clone();
                let req_c = req.clone();
                let cancel_c = cancel_rx.clone();

                let producer = tokio::spawn(async move {
                    dispatch_single(
                        &http_c,
                        &prov_c,
                        &key_c,
                        &req_c,
                        stall_timeout,
                        cancel_c,
                        tx,
                    )
                    .await
                });

                while let Some(evt) = rx.recv().await {
                    match &evt {
                        StreamEvent::TextDelta(t) => {
                            if first_token_ms.is_none() {
                                first_token_ms = Some(started.elapsed().as_millis() as u64);
                            }
                            emitted_any = true;
                            outcome.text.push_str(t);
                        }
                        StreamEvent::ThoughtDelta(t) => {
                            if first_token_ms.is_none() {
                                first_token_ms = Some(started.elapsed().as_millis() as u64);
                            }
                            emitted_any = true;
                            outcome.thought.push_str(t);
                        }
                        StreamEvent::ToolCall(tc) => {
                            if first_token_ms.is_none() {
                                first_token_ms = Some(started.elapsed().as_millis() as u64);
                            }
                            emitted_any = true;
                            outcome.tool_calls.push(tc.clone());
                        }
                        StreamEvent::Usage(u) => {
                            if u.input_tokens > 0 {
                                outcome.usage.input_tokens = u.input_tokens;
                            }
                            if u.output_tokens > 0 {
                                outcome.usage.output_tokens = u.output_tokens;
                            }
                            if u.cache_read_tokens > 0 {
                                outcome.usage.cache_read_tokens = u.cache_read_tokens;
                            }
                        }
                        StreamEvent::Done { .. } => {}
                    }
                    on_event(&evt);
                }

                let res = producer
                    .await
                    .unwrap_or_else(|e| Err(LlmError::Transient(format!("Stream task panicked: {e}"))));

                match res {
                    Ok(()) => {
                        outcome.duration_ms = started.elapsed().as_millis() as u64;
                        outcome.first_token_ms = first_token_ms.unwrap_or(outcome.duration_ms);
                        return Ok(outcome);
                    }
                    Err(LlmError::Cancelled) => return Err(LlmError::Cancelled),
                    Err(err) => {
                        // Never retry or fallback once partial tokens/tool calls were streamed to the user.
                        if emitted_any {
                            return Err(err);
                        }

                        // OpenCode Infinite auto-IP rotation on free-limit / 429
                        if is_infinite
                            && attempt + 1 < max_attempts
                            && matches!(err, LlmError::RateLimit { .. } | LlmError::QuotaExhausted(_) | LlmError::Transient(_))
                        {
                            let paths = crate::config::DaemonPaths::from_env();
                            let _ = crate::infinite::sidecar_request(
                                &paths,
                                http,
                                reqwest::Method::POST,
                                "/new-ip",
                                Some(serde_json::json!({})),
                                60,
                            )
                            .await;
                            last_err = Some(err);
                            continue;
                        }

                        let retry_same_key = err.can_retry_same_key() && attempt + 1 < max_attempts;
                        let rotate_key = err.can_rotate_key() && key_idx + 1 < keys.len();
                        let can_fb = err.can_fallback();

                        if retry_same_key && !matches!(err, LlmError::QuotaExhausted(_)) && !rotate_key {
                            let wait_secs = match &err {
                                LlmError::RateLimit {
                                    retry_after_secs: Some(s),
                                    ..
                                } => (*s).min(30),
                                _ => (1u64 << attempt).min(12),
                            };
                            last_err = Some(err);
                            tokio::time::sleep(Duration::from_secs(wait_secs)).await;
                            continue;
                        }

                        last_err = Some(err);
                        if rotate_key {
                            break; // try next key on same provider
                        }
                        if can_fb {
                            break; // break key attempts; outer loop may try next target
                        }
                        return Err(last_err.unwrap());
                    }
                }
            }

            // If error wasn't key-rotatable, don't keep looping remaining keys on this provider.
            if let Some(ref e) = last_err {
                if !e.can_rotate_key() {
                    break;
                }
            }
        }

        if let Some(ref e) = last_err {
            if !e.can_fallback() {
                return Err(e.clone());
            }
        }
    }

    Err(last_err.unwrap_or_else(|| LlmError::Fatal("All configured providers failed".to_string())))
}

async fn dispatch_single(
    http: &Client,
    provider: &CustomProvider,
    api_key: &str,
    req: &LlmRequest,
    stall_timeout: Duration,
    cancel_rx: watch::Receiver<bool>,
    tx: mpsc::Sender<StreamEvent>,
) -> Result<(), LlmError> {
    if provider.id == crate::agy::AGY_PROVIDER_ID {
        let paths = crate::config::DaemonPaths::from_env();
        return agy_ccpa::stream_ccpa(http, &paths, req, stall_timeout, cancel_rx, tx).await;
    }
    match provider.api_mode {
        ApiMode::OpenaiCompatible => {
            openai::stream_chat_completions(http, provider, api_key, req, stall_timeout, cancel_rx, tx)
                .await
        }
        ApiMode::OpenaiResponses => {
            openai::stream_responses(http, provider, api_key, req, stall_timeout, cancel_rx, tx).await
        }
        ApiMode::AnthropicCompatible => {
            anthropic::stream_messages(http, provider, api_key, req, stall_timeout, cancel_rx, tx).await
        }
        ApiMode::GeminiCompatible => {
            gemini::stream_generate_content(http, provider, api_key, req, stall_timeout, cancel_rx, tx)
                .await
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::collections::BTreeMap;

    fn sample_provider(id: &str, models: &[&str]) -> CustomProvider {
        CustomProvider {
            id: id.into(),
            name: id.into(),
            api_mode: ApiMode::OpenaiCompatible,
            base_url: "https://api.example.com/v1".into(),
            headers: BTreeMap::new(),
            disabled_headers: Vec::new(),
            api_key: "sk-primary-123456".into(),
            extra_api_keys: vec!["sk-backup-654321".into()],
            models: models.iter().map(|s| s.to_string()).collect(),
            default_model: models.first().copied().unwrap_or("").into(),
            enabled: true,
        }
    }

    #[test]
    fn resolves_primary_and_fallback_chain_without_duplicates() {
        let store = ProvidersStore {
            active_provider_id: Some("p1".into()),
            providers: vec![
                sample_provider("p1", &["m-fast", "m-pro"]),
                sample_provider("p2", &["m-backup"]),
            ],
            fallback_models: vec!["p1/m-pro".into(), "p2/m-backup".into(), "p1/m-fast".into()],
        };
        let chain = resolve_fallback_chain(&store, "p1/m-fast");
        assert_eq!(chain.len(), 3);
        assert_eq!(chain[0].model_ref, "p1/m-fast");
        assert_eq!(chain[1].model_ref, "p1/m-pro");
        assert_eq!(chain[2].model_ref, "p2/m-backup");
    }
}
