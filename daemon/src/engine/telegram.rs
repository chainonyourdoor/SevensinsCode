//! Telegram Remote Control Bot running directly inside `sevensinsd`.
//!
//! Long-polls Telegram Bot API (`getUpdates`) when enabled, enforces strict
//! `allowed_chat_ids` access control, and routes prompts/commands directly
//! into the Sevensins Native Engine.

use crate::config::{atomic_write, DaemonPaths};
use crate::engine::NativeEngine;
use reqwest::Client;
use serde::{Deserialize, Serialize};
use serde_json::{json, Value};
use std::fs;
use std::sync::Arc;
use std::time::Duration;

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
pub struct TelegramBotConfig {
    #[serde(default)]
    pub enabled: bool,
    #[serde(default)]
    pub bot_token: String,
    #[serde(default)]
    pub allowed_chat_ids: Vec<i64>,
    #[serde(default)]
    pub default_cwd: String,
}

impl TelegramBotConfig {
    pub fn load(paths: &DaemonPaths) -> Self {
        let path = paths.data_dir.join("telegram-bot.json");
        fs::read_to_string(&path)
            .ok()
            .and_then(|s| serde_json::from_str(&s).ok())
            .unwrap_or_default()
    }

    pub fn save(&self, paths: &DaemonPaths) -> Result<(), String> {
        let path = paths.data_dir.join("telegram-bot.json");
        let raw = serde_json::to_string_pretty(self).map_err(|e| e.to_string())?;
        atomic_write(&path, raw.as_bytes(), 0o600)
            .map_err(|e| format!("Failed saving telegram config: {e}"))
    }

    pub fn masked_view(&self) -> Value {
        json!({
            "enabled": self.enabled,
            "has_token": !self.bot_token.trim().is_empty(),
            "token_preview": crate::providers::mask_key(&self.bot_token),
            "allowed_chat_ids": self.allowed_chat_ids,
            "default_cwd": self.default_cwd
        })
    }
}

pub fn spawn_telegram_bot_loop(engine: Arc<NativeEngine>) {
    tokio::spawn(async move {
        let mut offset: i64 = 0;
        loop {
            let cfg = TelegramBotConfig::load(&engine.paths);
            if !cfg.enabled || cfg.bot_token.trim().is_empty() || cfg.allowed_chat_ids.is_empty() {
                tokio::time::sleep(Duration::from_secs(8)).await;
                continue;
            }
            let token = cfg.bot_token.trim().to_string();
            let url = format!("https://api.telegram.org/bot{token}/getUpdates");
            let resp = engine
                .http
                .get(&url)
                .query(&[
                    ("timeout", "25"),
                    ("offset", &offset.to_string()),
                ])
                .timeout(Duration::from_secs(35))
                .send()
                .await;

            let Ok(r) = resp else {
                tokio::time::sleep(Duration::from_secs(5)).await;
                continue;
            };
            if !r.status().is_success() {
                tokio::time::sleep(Duration::from_secs(8)).await;
                continue;
            }
            let Ok(val) = r.json::<Value>().await else {
                tokio::time::sleep(Duration::from_secs(3)).await;
                continue;
            };
            let Some(updates) = val.get("result").and_then(Value::as_array) else {
                continue;
            };

            for upd in updates {
                if let Some(uid) = upd.get("update_id").and_then(Value::as_i64) {
                    offset = offset.max(uid + 1);
                }
                let Some(msg) = upd.get("message") else { continue };
                let Some(chat_id) = msg.get("chat").and_then(|c| c.get("id")).and_then(Value::as_i64) else {
                    continue;
                };
                if !cfg.allowed_chat_ids.contains(&chat_id) {
                    continue;
                }
                let Some(text) = msg.get("text").and_then(Value::as_str).map(str::trim).filter(|s| !s.is_empty()) else {
                    continue;
                };

                let eng = Arc::clone(&engine);
                let tok = token.clone();
                let cwd_override = (!cfg.default_cwd.trim().is_empty()).then(|| cfg.default_cwd.clone());
                let text_owned = text.to_string();
                tokio::spawn(async move {
                    let reply = handle_telegram_message(&eng, &text_owned, cwd_override).await;
                    send_telegram_reply(&eng.http, &tok, chat_id, &reply).await;
                });
            }
        }
    });
}

async fn handle_telegram_message(
    engine: &Arc<NativeEngine>,
    text: &str,
    cwd_override: Option<String>,
) -> String {
    match text {
        "/start" | "/help" => {
            return "Sevensins Native Engine Remote\nCommands:\n/new — start fresh session\n/status — active session & goal status\n/stop — cancel running turn/goal\n/doctor — engine diagnostics\n/cost — usage stats\nOr send any coding prompt directly."
                .to_string();
        }
        "/new" => {
            return match engine.new_session(cwd_override).await {
                Ok(id) => format!("Started new session: {id}"),
                Err(e) => format!("Error: {e}"),
            };
        }
        "/stop" => {
            let _ = engine.cancel_turn().await;
            return "Cancellation requested.".to_string();
        }
        "/status" => {
            let snap = engine.build_snapshot().await;
            let goal_line = snap
                .active_goal
                .as_ref()
                .map(|g| format!("\nGoal: {} ({}/{})", g.status, g.turns_used, g.max_turns))
                .unwrap_or_default();
            return format!(
                "Sevensins ({}) | busy={} | cwd={}{goal_line}",
                snap.daemon_version, snap.busy, snap.cwd
            );
        }
        _ => {}
    }

    match engine.run_prompt_and_wait(text.to_string(), cwd_override).await {
        Ok(answer) => {
            if answer.trim().is_empty() {
                "(Completed with empty text output)".to_string()
            } else {
                answer
            }
        }
        Err(e) => format!("Error: {e}"),
    }
}

async fn send_telegram_reply(http: &Client, token: &str, chat_id: i64, text: &str) {
    let url = format!("https://api.telegram.org/bot{token}/sendMessage");
    let chars: Vec<char> = text.chars().collect();
    let chunk_size = 3900usize;
    let mut start = 0usize;
    while start < chars.len() {
        let end = (start + chunk_size).min(chars.len());
        let chunk: String = chars[start..end].iter().collect();
        let _ = http
            .post(&url)
            .json(&json!({
                "chat_id": chat_id,
                "text": chunk
            }))
            .timeout(Duration::from_secs(15))
            .send()
            .await;
        start = end;
    }
}
