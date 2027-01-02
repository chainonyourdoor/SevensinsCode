mod agy;
mod chat;
mod engine;
mod infinite;
mod profiles;
mod providers;
mod terminal;
mod workspace;

use crate::auth::{require_auth, AuthToken};
use crate::config::{DaemonPaths, DAEMON_VERSION};
use crate::engine::NativeEngine;
use crate::pty::PtyManager;
use crate::types::AttachmentRef;
use axum::extract::ws::{Message, WebSocket};
use axum::extract::{DefaultBodyLimit, State, WebSocketUpgrade};
use axum::middleware;
use axum::response::IntoResponse;
use axum::routing::{delete, get, post, put};
use axum::{Json, Router};
use futures_util::{SinkExt, StreamExt};
use reqwest::Client;
use serde_json::{json, Value};
use std::collections::HashMap;
use std::sync::{Arc, Mutex};
use tokio::sync::broadcast;

#[derive(Clone, serde::Serialize)]
pub struct ToolJobState {
    pub tool_id: String,
    pub action: String,
    pub status: String, // "running" | "done" | "error"
    pub phase: String,
    pub progress: f32,
    pub log: String,
    pub error: Option<String>,
}

#[derive(Clone)]
pub struct AppState {
    pub paths: DaemonPaths,
    pub engine: Arc<NativeEngine>,
    pub pty: Arc<PtyManager>,
    pub http: Client,
    pub events: broadcast::Sender<Value>,
    pub container_name: String,
    pub bind_addr: String,
    pub instance_id: String,
    pub tool_jobs: Arc<Mutex<HashMap<String, ToolJobState>>>,
    pub pkg_lock: Arc<tokio::sync::Mutex<()>>,
    pub agy_oauth: crate::agy::AgyOAuthManager,
}

pub fn build_router(state: AppState, token: AuthToken) -> Router {
    let protected = Router::new()
        .route("/ws", get(ws_handler))
        .route("/ws/terminal", get(ws_terminal_handler))
        // Chat & session management
        .route("/api/state", get(chat::get_state))
        .route("/api/auto-approve", post(chat::set_auto_approve))
        .route("/api/sessions", get(chat::list_sessions))
        .route("/api/sessions/new", post(chat::create_session))
        .route("/api/sessions/load", post(chat::load_session))
        .route("/api/sessions/fork", post(chat::fork_session))
        .route("/api/sessions/rename", post(chat::rename_session))
        .route("/api/sessions/delete", post(chat::delete_session))
        .route("/api/config", post(chat::set_config_option))
        .route("/api/prompt", post(chat::send_prompt))
        .route("/api/cancel", post(chat::cancel_turn))
        .route("/api/permission", post(chat::resolve_permission))
        // LLM Providers & fallbacks
        .route("/api/providers", get(providers::get_providers).post(providers::upsert_provider))
        .route("/api/providers/fallback", put(providers::set_fallback_models))
        .route("/api/providers/discover", post(providers::discover_provider_models))
        .route("/api/providers/{id}", delete(providers::delete_provider))
        .route("/api/providers/{id}/activate", post(providers::activate_provider))
        .route("/api/providers/{id}/test", post(providers::test_provider_route))
        // OpenCode Infinite IP-rotation plugin
        .route("/api/infinite/overview", get(infinite::get_infinite_overview))
        .route("/api/infinite/action", post(infinite::run_infinite_action))
        .route("/api/infinite/start", post(infinite::start_infinite_sidecar))
        .route("/api/infinite/stop", post(infinite::stop_infinite_sidecar))
        .route("/api/infinite/mode", post(infinite::set_infinite_mode))
        .route("/api/infinite/new-ip", post(infinite::infinite_new_ip))
        .route("/api/infinite/check-ip", post(infinite::infinite_check_ip))
        .route("/api/infinite/clear-burned", post(infinite::infinite_clear_burned))
        .route("/api/infinite/cancel", post(infinite::infinite_cancel))
        .route("/api/infinite/auto-connect", post(infinite::infinite_auto_connect))
        .route("/api/infinite/options", post(infinite::save_infinite_options))
        .route("/api/infinite/defaults", post(infinite::reset_infinite_defaults))
        .route("/api/infinite/proxy/fetch-list", post(infinite::infinite_fetch_proxy_list))
        .route("/api/infinite/diagnostics", get(infinite::get_infinite_diagnostics))
        .route("/api/infinite/refresh-models", post(infinite::refresh_infinite_models))
        // Agy Account (Standalone agy binary + OAuth, Vault Backup/Restore, Usage Quota)
        .route("/api/agy/overview", get(agy::get_agy_overview))
        .route("/api/agy/binary/action", post(agy::run_agy_binary_action))
        .route("/api/agy/switch", post(agy::switch_agy_account))
        .route("/api/agy/logout/{id}", post(agy::logout_agy_account))
        .route("/api/agy/usage", get(agy::get_agy_usage))
        .route("/api/agy/models/refresh", post(agy::refresh_agy_models))
        .route("/api/agy/vault/export", get(agy::export_agy_vault))
        .route("/api/agy/vault/import", post(agy::import_agy_vault))
        .route("/api/agy/oauth", get(agy::get_agy_oauth_state))
        .route("/api/agy/oauth/start", post(agy::start_agy_oauth))
        .route("/api/agy/oauth/code", post(agy::submit_agy_oauth))
        .route("/api/agy/oauth/cancel", post(agy::cancel_agy_oauth))
        // Agent Profiles (SOUL.md, AGENTS.md, profile Memory & approval-gated self-learned Skills)
        .route("/api/profiles", get(profiles::get_profiles_overview).post(profiles::create_profile_route))
        .route("/api/profiles/{id}", get(profiles::get_profile_detail).put(profiles::update_profile_route).delete(profiles::delete_profile_route))
        .route("/api/profiles/{id}/activate", post(profiles::activate_profile_route))
        .route("/api/profiles/{id}/file", put(profiles::save_profile_file_route))
        .route("/api/profiles/{id}/memories", post(profiles::add_profile_memory_route))
        .route("/api/profiles/{id}/memories/{mem_id}", put(profiles::update_profile_memory_route).delete(profiles::delete_profile_memory_route))
        .route("/api/profiles/{id}/skills", post(profiles::upsert_profile_skill_route))
        .route("/api/profiles/{id}/skills/{slug}", put(profiles::toggle_profile_skill_route).delete(profiles::delete_profile_skill_route))
        .route("/api/profiles/skills/pending/{proposal_id}/approve", post(profiles::approve_pending_skill_route))
        .route("/api/profiles/skills/pending/{proposal_id}/dismiss", post(profiles::dismiss_pending_skill_route))
        // Native Engine (goals, context, checkpoints, queue, memories, codegraph, mcp, hooks, search, cron, telegram, debug)
        .route("/api/engine/goal", get(engine::get_goal))
        .route("/api/engine/goal/start", post(engine::start_goal))
        .route("/api/engine/goal/stop", post(engine::stop_goal))
        .route("/api/engine/goal/resume", post(engine::resume_goal))
        .route("/api/engine/session/context", get(engine::get_session_context).put(engine::update_session_context))
        .route("/api/engine/usage", get(engine::get_usage_stats))
        .route("/api/engine/context-breakdown", get(engine::get_context_breakdown))
        .route("/api/engine/env-doctor", get(engine::get_env_doctor))
        .route("/api/engine/env-tools/action", post(engine::run_env_tool_action))
        .route("/api/engine/env-tools/jobs", get(engine::get_env_tool_jobs))
        .route("/api/engine/improve-prompt", post(engine::improve_prompt_route))
        .route("/api/engine/config-file", get(engine::get_config_file).put(engine::save_config_file).delete(engine::delete_config_file))
        .route("/api/engine/repo-map", get(engine::get_repo_map))
        .route("/api/engine/mcp/tools", get(engine::get_mcp_tools))
        .route("/api/engine/mcp/reload", post(engine::reload_mcp_tools))
        .route("/api/engine/hooks", get(engine::get_hooks))
        .route("/api/engine/search-config", get(engine::get_search_config).put(engine::update_search_config))
        .route("/api/engine/automations", get(engine::list_automations).post(engine::create_automation_route))
        .route("/api/engine/automations/{id}/toggle", post(engine::toggle_automation_route))
        .route("/api/engine/automations/{id}", delete(engine::delete_automation_route))
        .route("/api/engine/telegram", get(engine::get_telegram_config).put(engine::update_telegram_config))
        .route("/api/engine/request-log", get(engine::get_request_log))
        .route("/api/engine/device/status", get(engine::get_device_bridge_status))
        .route("/api/engine/checkpoints", get(engine::list_checkpoints))
        .route("/api/engine/checkpoints/{id}/rewind", post(engine::rewind_checkpoint))
        .route("/api/engine/queue", get(engine::list_queue).post(engine::enqueue_prompt))
        .route("/api/engine/queue/{id}", delete(engine::delete_queued_prompt))
        .route("/api/engine/memories", get(engine::list_structured_memories).post(engine::upsert_structured_memory))
        .route("/api/engine/memories/{id}", delete(engine::delete_structured_memory))
        // Workspace FS, Git, Uploads & Ecosystem
        .route("/api/dirs", get(workspace::get_dirs))
        .route("/api/fs/preview", get(workspace::get_file_preview))
        .route("/api/fs/mkdir", post(workspace::mkdir_route))
        .route("/api/fs/file", post(workspace::create_file_route).put(workspace::save_file_route))
        .route("/api/fs/rename", post(workspace::rename_fs_route))
        .route("/api/fs/delete", post(workspace::delete_fs_route))
        .route("/api/fs/search", get(workspace::search_workspace_files_route))
        .route("/api/workspace/exec", post(workspace::exec_workspace_command_route))
        .route("/api/workspace/ssh", get(workspace::list_ssh_hosts_route).post(workspace::upsert_ssh_host_route))
        .route("/api/workspace/ssh/{id}", delete(workspace::delete_ssh_host_route))
        .route("/api/workspace/ssh/{id}/test", post(workspace::test_ssh_host_route))
        .route("/api/git/status", get(workspace::git_status_route))
        .route("/api/git/diff", get(workspace::git_diff_route))
        .route("/api/git/log", get(workspace::git_log_route))
        .route("/api/git/commit", post(workspace::git_commit_route))
        .route("/api/git/push", post(workspace::git_push_route))
        .route("/api/git/pull", post(workspace::git_pull_route))
        .route("/api/ecosystem/overview", get(workspace::get_ecosystem_overview))
        .route("/api/ecosystem/mcp", post(workspace::upsert_mcp_route).delete(workspace::delete_mcp_route))
        .route("/api/memories", get(workspace::get_memories).put(workspace::put_memories))
        .route("/api/uploads", get(workspace::list_uploads).post(workspace::upload_file).delete(workspace::clear_uploads))
        .route("/api/uploads/{name}", get(workspace::get_upload_file))
        // Real Linux PTY terminal
        .route("/api/terminal/start", post(terminal::start_terminal))
        .route("/api/terminal/state", get(terminal::get_terminal_state))
        .route("/api/terminal/input", post(terminal::send_terminal_input))
        .route("/api/terminal/resize", post(terminal::resize_terminal))
        .route("/api/terminal/stop", post(terminal::stop_terminal))
        .layer(DefaultBodyLimit::max(64 * 1024 * 1024))
        .route_layer(middleware::from_fn_with_state(token, require_auth));

    Router::new()
        .route("/health", get(health))
        .merge(protected)
        .with_state(state)
}

async fn health(State(state): State<AppState>) -> impl IntoResponse {
    let busy = state.engine.has_active_work().await;
    Json(json!({
        "busy": busy,
        "ok": true,
        "service": "sevensinscoded",
        "version": DAEMON_VERSION,
        "container_name": state.container_name,
        "bind_addr": state.bind_addr,
        "instance_id": state.instance_id,
    }))
}

async fn ws_handler(ws: WebSocketUpgrade, State(state): State<AppState>) -> impl IntoResponse {
    ws.on_upgrade(move |socket| handle_ws(socket, state))
}

async fn ws_terminal_handler(ws: WebSocketUpgrade, State(state): State<AppState>) -> impl IntoResponse {
    ws.on_upgrade(move |socket| handle_terminal_ws(socket, state))
}

async fn handle_terminal_ws(socket: WebSocket, state: AppState) {
    let (mut ws_tx, mut ws_rx) = socket.split();
    let mut rx = state.pty.subscribe();

    let initial = match state.pty.state() {
        Some(s) if s.running => Some(s),
        _ => {
            let cwd = state.engine.active_cwd().await;
            state.pty.start(Some(&cwd), 80, 28).ok()
        }
    };
    if let Some(snap) = initial {
        if let Ok(txt) = serde_json::to_string(&json!({ "type": "terminal", "snapshot": snap })) {
            if ws_tx.send(Message::Text(txt.into())).await.is_err() {
                return;
            }
        }
    }

    let pty_for_send = Arc::clone(&state.pty);
    let send_task = tokio::spawn(async move {
        loop {
            match rx.recv().await {
                Ok(snap) => {
                    if let Ok(txt) = serde_json::to_string(&json!({ "type": "terminal", "snapshot": snap })) {
                        if ws_tx.send(Message::Text(txt.into())).await.is_err() {
                            break;
                        }
                    }
                }
                Err(broadcast::error::RecvError::Lagged(_)) => {
                    if let Some(snap) = pty_for_send.state() {
                        if let Ok(txt) = serde_json::to_string(&json!({ "type": "terminal", "snapshot": snap })) {
                            if ws_tx.send(Message::Text(txt.into())).await.is_err() {
                                break;
                            }
                        }
                    }
                }
                Err(broadcast::error::RecvError::Closed) => break,
            }
        }
    });

    while let Some(Ok(msg)) = ws_rx.next().await {
        if let Message::Text(text) = msg {
            if let Ok(val) = serde_json::from_str::<Value>(text.as_str()) {
                let kind = val.get("type").and_then(Value::as_str).unwrap_or("");
                match kind {
                    "input" => {
                        if let Some(data) = val.get("data").and_then(Value::as_str) {
                            let _ = state.pty.write_raw(data);
                        }
                    }
                    "resize" => {
                        let cols = val.get("cols").and_then(Value::as_u64).unwrap_or(80) as u16;
                        let rows = val.get("rows").and_then(Value::as_u64).unwrap_or(28) as u16;
                        let _ = state.pty.resize(cols, rows);
                    }
                    "restart" => {
                        let cwd = val.get("cwd").and_then(Value::as_str).map(String::from);
                        let resolved = match cwd {
                            Some(c) if !c.trim().is_empty() => c,
                            _ => state.engine.active_cwd().await,
                        };
                        let _ = state.pty.start(Some(&resolved), 80, 28);
                    }
                    "stop" => {
                        state.pty.stop();
                    }
                    _ => {}
                }
            }
        }
    }

    send_task.abort();
}

async fn handle_ws(socket: WebSocket, state: AppState) {
    let (mut ws_tx, mut ws_rx) = socket.split();
    state.engine.device_bridge.client_connected();

    let mut rx = state.events.subscribe();
    let snapshot = state.engine.build_snapshot().await;
    let init = json!({
        "type": "state",
        "state": snapshot
    });
    if let Ok(txt) = serde_json::to_string(&init) {
        if ws_tx.send(Message::Text(txt.into())).await.is_err() {
            state.engine.device_bridge.client_disconnected();
            return;
        }
    }

    let send_engine = Arc::clone(&state.engine);
    let send_task = tokio::spawn(async move {
        loop {
            match rx.recv().await {
                Ok(evt) => {
                    if let Ok(txt) = serde_json::to_string(&evt) {
                        if ws_tx.send(Message::Text(txt.into())).await.is_err() {
                            break;
                        }
                    }
                }
                Err(broadcast::error::RecvError::Lagged(_)) => {
                    let fresh = send_engine.build_snapshot().await;
                    let resync = json!({ "type": "state", "state": fresh });
                    if let Ok(txt) = serde_json::to_string(&resync) {
                        if ws_tx.send(Message::Text(txt.into())).await.is_err() {
                            break;
                        }
                    }
                }
                Err(broadcast::error::RecvError::Closed) => break,
            }
        }
    });

    while let Some(Ok(msg)) = ws_rx.next().await {
        if let Message::Text(text) = msg {
            if let Ok(val) = serde_json::from_str::<Value>(text.as_str()) {
                let kind = val.get("type").and_then(|v| v.as_str()).unwrap_or("");
                match kind {
                    "prompt" => {
                        let prompt_text = val.get("text").and_then(Value::as_str).unwrap_or("").to_string();
                        let atts: Vec<AttachmentRef> = val
                            .get("attachments")
                            .and_then(|v| serde_json::from_value(v.clone()).ok())
                            .unwrap_or_default();
                        if let Err(e) = state.engine.send_prompt(prompt_text, atts).await {
                            let _ = state.events.send(json!({ "type": "error", "message": e }));
                        }
                    }
                    "cancel" => {
                        let _ = state.engine.cancel_turn().await;
                    }
                    "permission_response" => {
                        let rpc_id = val.get("rpc_id").and_then(Value::as_str).unwrap_or("");
                        let opt_id = val.get("option_id").and_then(Value::as_str).unwrap_or("");
                        let auto = val.get("auto_approve").and_then(Value::as_bool).unwrap_or(false);
                        let _ = state.engine.resolve_permission(rpc_id, opt_id, auto).await;
                    }
                    "device_rpc_response" => {
                        let call_id = val.get("call_id").and_then(Value::as_str).unwrap_or("");
                        let ok = val.get("ok").and_then(Value::as_bool).unwrap_or(false);
                        let output = val.get("output").and_then(Value::as_str).unwrap_or("").to_string();
                        if !call_id.is_empty() {
                            state.engine.device_bridge.resolve_response(call_id, ok, output).await;
                        }
                    }
                    _ => {}
                }
            }
        }
    }

    state.engine.device_bridge.client_disconnected();
    send_task.abort();
}
