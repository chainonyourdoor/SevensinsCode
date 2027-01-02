//! Thin Antigravity Cloud Code PA streaming adapter (`v1internal:streamGenerateContent?alt=sse`).
//!
//! Reuses `gemini::build_generate_content_body` and `gemini::parse_gemini_sse_stream` as SSOT
//! for both Gemini and Claude models hosted on Antigravity, adding only:
//! - Unified / legacy Google OAuth token loading & single-flight refresh
//! - `X-Aicode-Account-Track: consumer` + `loadCodeAssist` project discovery
//! - Cloud Code PA request envelope wrapping

use super::gemini::{
    build_generate_content_body, parse_gemini_sse_stream, GeminiRequestOptions,
};
use super::{classify_http_error, parse_retry_after, LlmError, LlmRequest, StreamEvent};
use crate::agy::{
    agy_live_auth_dir, agy_profile_auth_dir, configure_agy_cmd, copy_agy_auth_bundle,
    find_agy_binary, load_agy_state, resolve_agy_raw_model_id,
};
use crate::config::{atomic_write, DaemonPaths};
use chrono::{DateTime, Duration as ChronoDuration, SecondsFormat, Utc};
use reqwest::Client;
use serde_json::{json, Value};
use std::collections::HashMap;
use std::fs;
use std::path::PathBuf;
use std::process::Stdio;
use std::sync::{Mutex as StdMutex, OnceLock};
use std::time::Duration;
use tokio::process::Command;
use tokio::sync::{mpsc, watch, Mutex as AsyncMutex};

const CCPA_DAILY_ENDPOINT: &str = "https://daily-cloudcode-pa.googleapis.com";
const OAUTH_TOKEN_ENDPOINT: &str = "https://oauth2.googleapis.com/token";
const AGY_TOKEN_FILE: &str = "antigravity-oauth-token-unified";

const ANTIGRAVITY_HUB_USER_AGENT: &str =
    "antigravity/hub/2.24.0 (aidev_client; os_type=darwin; arch=arm64; cl=1000335682)";
const ACCOUNT_TRACK_HEADER: &str = "X-Aicode-Account-Track";
const ACCOUNT_TRACK_CONSUMER: &str = "consumer";
const FALLBACK_PROJECT_ID: &str = "rising-fact-p41fc";

static REFRESH_LOCK: OnceLock<AsyncMutex<()>> = OnceLock::new();
static PROJECT_CACHE: OnceLock<StdMutex<HashMap<String, String>>> = OnceLock::new();

fn refresh_lock() -> &'static AsyncMutex<()> {
    REFRESH_LOCK.get_or_init(|| AsyncMutex::new(()))
}

fn project_cache() -> &'static StdMutex<HashMap<String, String>> {
    PROJECT_CACHE.get_or_init(|| StdMutex::new(HashMap::new()))
}

/// Clear cached Cloud Code project IDs (called on account switch, logout, or vault import).
pub fn invalidate_cache() {
    if let Ok(mut map) = project_cache().lock() {
        map.clear();
    }
}

#[derive(Debug, Clone)]
struct AgyAuthToken {
    access_token: String,
    refresh_token: String,
    expiry: Option<DateTime<Utc>>,
    unified: bool,
    cache_key: String,
}

impl AgyAuthToken {
    fn is_expiring_soon(&self) -> bool {
        match self.expiry {
            Some(exp) => exp <= Utc::now() + ChronoDuration::seconds(120),
            None => false,
        }
    }
}

fn token_file_path(paths: &DaemonPaths) -> PathBuf {
    agy_live_auth_dir(paths).join(AGY_TOKEN_FILE)
}

fn parse_token_doc(raw: &str) -> Result<(Value, AgyAuthToken), LlmError> {
    let doc: Value = serde_json::from_str(raw)
        .map_err(|e| LlmError::Auth(format!("Invalid Agy OAuth token JSON: {e}")))?;
    let tok_obj = doc
        .get("token")
        .and_then(Value::as_object)
        .ok_or_else(|| LlmError::Auth("Agy OAuth token file is missing 'token' object".into()))?;
    let access_token = tok_obj
        .get("access_token")
        .and_then(Value::as_str)
        .unwrap_or("")
        .trim()
        .to_string();
    let refresh_token = tok_obj
        .get("refresh_token")
        .and_then(Value::as_str)
        .unwrap_or("")
        .trim()
        .to_string();
    let expiry = tok_obj
        .get("expiry")
        .and_then(Value::as_str)
        .and_then(|s| DateTime::parse_from_rfc3339(s.trim()).ok())
        .map(|dt| dt.with_timezone(&Utc));
    let unified = doc
        .get("unified")
        .and_then(Value::as_bool)
        .unwrap_or(false);
    let email = doc
        .get("id_token_email")
        .and_then(Value::as_str)
        .unwrap_or("")
        .trim();
    let cache_key = if !email.is_empty() {
        format!("{email}:{unified}")
    } else if !refresh_token.is_empty() {
        let prefix: String = refresh_token.chars().take(16).collect();
        format!("{prefix}:{unified}")
    } else {
        format!("live:{unified}")
    };

    if access_token.is_empty() && refresh_token.is_empty() {
        return Err(LlmError::Auth(
            "Agy Account is not signed in. Sign in via Settings → Agy Account.".into(),
        ));
    }

    Ok((
        doc,
        AgyAuthToken {
            access_token,
            refresh_token,
            expiry,
            unified,
            cache_key,
        },
    ))
}

fn read_live_token(paths: &DaemonPaths) -> Result<(Value, AgyAuthToken), LlmError> {
    let path = token_file_path(paths);
    let raw = fs::read_to_string(&path).map_err(|_| {
        LlmError::Auth(
            "Agy Account token not found. Sign in via Settings → Agy Account.".into(),
        )
    })?;
    parse_token_doc(&raw)
}

async fn ensure_valid_token(
    paths: &DaemonPaths,
    http: &Client,
    force_refresh: bool,
) -> Result<AgyAuthToken, LlmError> {
    let (_, initial) = read_live_token(paths)?;
    if !force_refresh && !initial.access_token.is_empty() && !initial.is_expiring_soon() {
        return Ok(initial);
    }

    let _guard = refresh_lock().lock().await;
    // Re-check after acquiring lock in case another concurrent task already refreshed it
    let (mut doc, current) = read_live_token(paths)?;
    if !force_refresh && !current.access_token.is_empty() && !current.is_expiring_soon() {
        return Ok(current);
    }
    if current.refresh_token.is_empty() {
        if !current.access_token.is_empty() && !force_refresh {
            return Ok(current);
        }
        return Err(LlmError::Auth(
            "Agy OAuth refresh token missing. Re-sign in via Settings → Agy Account.".into(),
        ));
    }

    // 1. Primary path: delegate refresh to the official local `agy` binary so OAuth client
    // credentials stay inside the installed CLI and never need to be stored in this repo.
    if let Some(bin) = find_agy_binary(paths) {
        let mut cmd = Command::new(bin);
        cmd.args(["usage", "--json"])
            .stdin(Stdio::null())
            .stdout(Stdio::null())
            .stderr(Stdio::null());
        configure_agy_cmd(&mut cmd, &paths.home_dir);
        let _ = tokio::time::timeout(Duration::from_secs(20), cmd.status()).await;

        if let Ok((_, reloaded)) = read_live_token(paths) {
            let token_changed = reloaded.access_token != current.access_token;
            if !reloaded.access_token.is_empty() && (token_changed || !reloaded.is_expiring_soon()) {
                sync_live_token_to_active_profile(paths);
                return Ok(reloaded);
            }
        }
    }

    // 2. Optional direct OAuth refresh if user explicitly provided OAuth client env vars
    // (useful on headless/vault-only containers without the `agy` binary installed).
    let env_client_id = std::env::var("SEVENSINS_AGY_CLIENT_ID").unwrap_or_default();
    let env_client_secret = std::env::var("SEVENSINS_AGY_CLIENT_SECRET").unwrap_or_default();
    if env_client_id.trim().is_empty() || env_client_secret.trim().is_empty() {
        if !current.access_token.is_empty() && !force_refresh {
            return Ok(current);
        }
        return Err(LlmError::Auth(
            "Agy OAuth access token expired and could not be refreshed. Ensure `agy` is installed and re-sign in via Settings → Agy Account."
                .into(),
        ));
    }

    let form = [
        ("grant_type", "refresh_token"),
        ("refresh_token", current.refresh_token.as_str()),
        ("client_id", env_client_id.trim()),
        ("client_secret", env_client_secret.trim()),
    ];

    let resp = http
        .post(OAUTH_TOKEN_ENDPOINT)
        .form(&form)
        .timeout(Duration::from_secs(20))
        .send()
        .await
        .map_err(|e| LlmError::Transient(format!("Agy OAuth refresh network error: {e}")))?;

    if !resp.status().is_success() {
        let status = resp.status().as_u16();
        let body = resp.text().await.unwrap_or_default();
        if body.contains("invalid_grant") {
            return Err(LlmError::Auth(
                "Agy OAuth session expired (invalid_grant). Re-sign in via Settings → Agy Account."
                    .into(),
            ));
        }
        return Err(classify_http_error(status, &body, None));
    }

    let refreshed: Value = resp
        .json()
        .await
        .map_err(|e| LlmError::Transient(format!("Invalid Agy OAuth refresh response: {e}")))?;
    let new_access = refreshed
        .get("access_token")
        .and_then(Value::as_str)
        .unwrap_or("")
        .trim()
        .to_string();
    if new_access.is_empty() {
        return Err(LlmError::Auth(
            "Agy OAuth refresh did not return an access_token".into(),
        ));
    }
    let expires_in = refreshed
        .get("expires_in")
        .and_then(Value::as_i64)
        .unwrap_or(3599)
        .clamp(60, 86_400);
    let new_expiry = Utc::now() + ChronoDuration::seconds(expires_in);
    let new_refresh = refreshed
        .get("refresh_token")
        .and_then(Value::as_str)
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .map(str::to_string)
        .unwrap_or_else(|| current.refresh_token.clone());

    if let Some(tok_map) = doc.get_mut("token").and_then(Value::as_object_mut) {
        tok_map.insert("access_token".to_string(), json!(new_access));
        tok_map.insert("refresh_token".to_string(), json!(new_refresh));
        tok_map.insert(
            "expiry".to_string(),
            json!(new_expiry.to_rfc3339_opts(SecondsFormat::Nanos, true)),
        );
    }
    if let Ok(serialized) = serde_json::to_string_pretty(&doc) {
        let live_path = token_file_path(paths);
        let _ = atomic_write(&live_path, serialized.as_bytes(), 0o600);
        sync_live_token_to_active_profile(paths);
    }

    Ok(AgyAuthToken {
        access_token: new_access,
        refresh_token: new_refresh,
        expiry: Some(new_expiry),
        unified: current.unified,
        cache_key: current.cache_key,
    })
}

fn sync_live_token_to_active_profile(paths: &DaemonPaths) {
    let state = load_agy_state(paths);
    if let Some(ref active_id) = state.active_profile_id {
        let _ = copy_agy_auth_bundle(
            &agy_live_auth_dir(paths),
            &agy_profile_auth_dir(paths, active_id),
        );
    }
}

async fn resolve_project_id(http: &Client, auth: &AgyAuthToken) -> String {
    if let Ok(map) = project_cache().lock() {
        if let Some(cached) = map.get(&auth.cache_key) {
            return cached.clone();
        }
    }

    let url = format!("{CCPA_DAILY_ENDPOINT}/v1internal:loadCodeAssist");
    let mut req = http
        .post(&url)
        .header("Authorization", format!("Bearer {}", auth.access_token))
        .header("Content-Type", "application/json")
        .header("User-Agent", ANTIGRAVITY_HUB_USER_AGENT)
        .json(&json!({
            "metadata": {
                "ideType": "ANTIGRAVITY"
            }
        }))
        .timeout(Duration::from_secs(15));
    if auth.unified {
        req = req.header(ACCOUNT_TRACK_HEADER, ACCOUNT_TRACK_CONSUMER);
    }

    let resolved = match req.send().await {
        Ok(resp) if resp.status().is_success() => resp
            .json::<Value>()
            .await
            .ok()
            .and_then(|v| extract_project_id(&v)),
        _ => None,
    };

    if let Some(project_id) = resolved {
        if let Ok(mut map) = project_cache().lock() {
            map.insert(auth.cache_key.clone(), project_id.clone());
        }
        return project_id;
    }

    FALLBACK_PROJECT_ID.to_string()
}

fn extract_project_id(payload: &Value) -> Option<String> {
    let field = payload.get("cloudaicompanionProject")?;
    let raw = field
        .as_str()
        .or_else(|| field.get("id").and_then(Value::as_str))?;
    let trimmed = raw.trim();
    if trimmed.is_empty() || trimmed.eq_ignore_ascii_case("default-cli-project") {
        None
    } else {
        Some(trimmed.to_string())
    }
}

/// Build the Cloud Code PA envelope wrapping the shared Gemini request body.
pub fn build_ccpa_envelope(
    project_id: &str,
    raw_model: &str,
    req: &LlmRequest,
) -> Value {
    let is_claude = raw_model.to_ascii_lowercase().contains("claude");
    let inner = build_generate_content_body(
        req,
        raw_model,
        GeminiRequestOptions {
            include_tool_call_ids: is_claude,
            fallback_thought_signature: !is_claude,
            claude_compat: is_claude,
            omit_thinking_budget: !is_claude,
        },
    );

    json!({
        "project": project_id,
        "model": raw_model,
        "userAgent": "antigravity",
        "requestType": "agent",
        "requestId": format!("agent-{}", uuid::Uuid::new_v4()),
        "request": inner
    })
}

/// Stream a completion from Antigravity Cloud Code PA directly into the Native Engine.
pub async fn stream_ccpa(
    http: &Client,
    paths: &DaemonPaths,
    req: &LlmRequest,
    stall_timeout: Duration,
    mut cancel_rx: watch::Receiver<bool>,
    tx: mpsc::Sender<StreamEvent>,
) -> Result<(), LlmError> {
    if *cancel_rx.borrow() {
        return Err(LlmError::Cancelled);
    }

    let raw_model = resolve_agy_raw_model_id(paths, &req.model, req.thinking.as_str());
    let url = format!("{CCPA_DAILY_ENDPOINT}/v1internal:streamGenerateContent?alt=sse");

    for attempt in 0..2u8 {
        if *cancel_rx.borrow() {
            return Err(LlmError::Cancelled);
        }
        let auth = ensure_valid_token(paths, http, attempt > 0).await?;
        let project_id = resolve_project_id(http, &auth).await;
        let envelope = build_ccpa_envelope(&project_id, &raw_model, req);

        let mut builder = http
            .post(&url)
            .header("Authorization", format!("Bearer {}", auth.access_token))
            .header("Content-Type", "application/json")
            .header("Accept", "text/event-stream")
            .header("User-Agent", ANTIGRAVITY_HUB_USER_AGENT)
            .json(&envelope);
        if auth.unified {
            builder = builder.header(ACCOUNT_TRACK_HEADER, ACCOUNT_TRACK_CONSUMER);
        }

        let resp = tokio::select! {
            biased;
            _ = cancel_rx.changed() => {
                if *cancel_rx.borrow() {
                    return Err(LlmError::Cancelled);
                }
                return Err(LlmError::Transient("Cancelled signal changed".into()));
            }
            r = builder.send() => r.map_err(|e| LlmError::Transient(format!("Network error: {e}")))?,
        };

        if resp.status().as_u16() == 401 && attempt == 0 {
            // Token may have been revoked/rotated early; force one OAuth refresh and retry.
            invalidate_cache();
            continue;
        }

        if !resp.status().is_success() {
            let status = resp.status().as_u16();
            let retry_after = parse_retry_after(resp.headers());
            let text = resp.text().await.unwrap_or_default();
            return Err(classify_http_error(status, &text, retry_after));
        }

        return parse_gemini_sse_stream(resp, stall_timeout, cancel_rx, tx, true).await;
    }

    Err(LlmError::Auth(
        "Agy Account authentication failed after token refresh. Re-sign in via Settings → Agy Account."
            .into(),
    ))
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::engine::llm::{LlmContentPart, LlmMessage, LlmToolCall, ThinkingLevel};

    #[test]
    fn extracts_real_project_id_and_rejects_local_placeholder() {
        assert_eq!(
            extract_project_id(&json!({ "cloudaicompanionProject": "aicode-consumers" })).as_deref(),
            Some("aicode-consumers")
        );
        assert_eq!(
            extract_project_id(&json!({ "cloudaicompanionProject": { "id": "my-proj-123" } }))
                .as_deref(),
            Some("my-proj-123")
        );
        assert_eq!(
            extract_project_id(&json!({ "cloudaicompanionProject": "default-cli-project" })),
            None
        );
    }

    #[test]
    fn parses_unified_token_document() {
        let raw = r#"{
            "token": {
                "access_token": "ya29.abc",
                "refresh_token": "1//xyz",
                "expiry": "2099-01-01T00:00:00Z"
            },
            "unified": true,
            "id_token_email": "dev@example.com"
        }"#;
        let (_, tok) = parse_token_doc(raw).unwrap();
        assert_eq!(tok.access_token, "ya29.abc");
        assert_eq!(tok.refresh_token, "1//xyz");
        assert!(tok.unified);
        assert!(!tok.is_expiring_soon());
    }

    #[test]
    fn builds_ccpa_envelope_for_gemini_and_claude() {
        let req = LlmRequest {
            model: "gemini-4-neon".into(),
            system_prompt: "System".into(),
            messages: vec![
                LlmMessage::User {
                    parts: vec![LlmContentPart::Text("hi".into())],
                },
                LlmMessage::Assistant {
                    text: String::new(),
                    thought: String::new(),
                    tool_calls: vec![LlmToolCall {
                        id: "toolu_1".into(),
                        name: "ping".into(),
                        arguments: json!({}),
                        thought_signature: None,
                    }],
                },
            ],
            tools: Vec::new(),
            thinking: ThinkingLevel::High,
            max_tokens: 8192,
        };

        let gem = build_ccpa_envelope("aicode-consumers", "gemini-4-neon-high", &req);
        assert_eq!(gem["project"], "aicode-consumers");
        assert_eq!(gem["model"], "gemini-4-neon-high");
        assert_eq!(gem["userAgent"], "antigravity");
        assert_eq!(gem["requestType"], "agent");
        assert!(gem["request"]["contents"][1]["parts"][0]["thoughtSignature"].is_string());

        let cl = build_ccpa_envelope("aicode-consumers", "claude-sonnet-5-5-high", &req);
        assert_eq!(cl["model"], "claude-sonnet-5-5-high");
        assert_eq!(cl["request"]["contents"][1]["parts"][0]["functionCall"]["id"], "toolu_1");
        assert!(cl["request"]["contents"][1]["parts"][0].get("thoughtSignature").is_none());
    }
}
