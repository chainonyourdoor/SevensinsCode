use super::AppState;
use crate::engine::db::StructuredMemory;
use crate::engine::goal::GoalStartSpec;
use crate::engine::hooks::load_hooks;
use crate::engine::scheduler::{create_automation, CreateAutomationSpec};
use crate::engine::telegram::TelegramBotConfig;
use crate::engine::tools::codegraph::build_repo_map;
use crate::engine::tools::web::SearchProvidersConfig;
use crate::types::AttachmentRef;
use axum::extract::{Path as AxumPath, Query, State};
use axum::http::StatusCode;
use axum::response::IntoResponse;
use axum::Json;
use serde::Deserialize;
use serde_json::json;
use std::path::PathBuf;

#[derive(Deserialize)]
pub(super) struct SessionFilterQuery {
    session_id: Option<String>,
    cwd: Option<String>,
}

pub(super) async fn list_checkpoints(
    State(state): State<AppState>,
    Query(q): Query<SessionFilterQuery>,
) -> impl IntoResponse {
    match state.engine.list_checkpoints(q.session_id.as_deref()).await {
        Ok(checkpoints) => Json(json!({ "ok": true, "checkpoints": checkpoints })).into_response(),
        Err(e) => (StatusCode::BAD_REQUEST, Json(json!({ "error": e }))).into_response(),
    }
}

pub(super) async fn rewind_checkpoint(
    State(state): State<AppState>,
    AxumPath(id): AxumPath<String>,
) -> impl IntoResponse {
    match state.engine.rewind_checkpoint(&id).await {
        Ok(message) => Json(json!({ "ok": true, "message": message })).into_response(),
        Err(e) => (StatusCode::BAD_REQUEST, Json(json!({ "error": e }))).into_response(),
    }
}

pub(super) async fn list_queue(
    State(state): State<AppState>,
    Query(q): Query<SessionFilterQuery>,
) -> impl IntoResponse {
    match state.engine.list_queue(q.session_id.as_deref()).await {
        Ok(items) => Json(json!({ "ok": true, "queue": items })).into_response(),
        Err(e) => (StatusCode::INTERNAL_SERVER_ERROR, Json(json!({ "error": e }))).into_response(),
    }
}

#[derive(Deserialize)]
pub(super) struct EnqueueBody {
    text: String,
    #[serde(default)]
    attachments: Vec<AttachmentRef>,
    #[serde(default = "default_steer")]
    steer_mode: String,
}

fn default_steer() -> String {
    "steer".to_string()
}

pub(super) async fn enqueue_prompt(
    State(state): State<AppState>,
    Json(body): Json<EnqueueBody>,
) -> impl IntoResponse {
    match state.engine.enqueue_prompt(body.text, body.attachments, body.steer_mode).await {
        Ok(item) => Json(json!({ "ok": true, "item": item })).into_response(),
        Err(e) => (StatusCode::BAD_REQUEST, Json(json!({ "error": e }))).into_response(),
    }
}

pub(super) async fn delete_queued_prompt(
    State(state): State<AppState>,
    AxumPath(id): AxumPath<String>,
) -> impl IntoResponse {
    match state.engine.db.remove_queued_prompt(&id) {
        Ok(removed) => Json(json!({ "ok": true, "removed": removed })).into_response(),
        Err(e) => (StatusCode::INTERNAL_SERVER_ERROR, Json(json!({ "error": e }))).into_response(),
    }
}

pub(super) async fn list_structured_memories(
    State(state): State<AppState>,
    Query(q): Query<SessionFilterQuery>,
) -> impl IntoResponse {
    match state.engine.db.list_memories(q.cwd.as_deref()) {
        Ok(memories) => Json(json!({ "ok": true, "memories": memories })).into_response(),
        Err(e) => (StatusCode::INTERNAL_SERVER_ERROR, Json(json!({ "error": e }))).into_response(),
    }
}

#[derive(Deserialize)]
pub(super) struct UpsertMemoryBody {
    id: Option<String>,
    #[serde(default = "default_folder")]
    folder: String,
    #[serde(default = "default_scope")]
    scope: String,
    #[serde(default)]
    project_cwd: String,
    content: String,
    #[serde(default)]
    triggers: Vec<String>,
    #[serde(default)]
    only_when_triggered: bool,
    #[serde(default)]
    pinned: bool,
}

fn default_folder() -> String {
    "Fact".to_string()
}

fn default_scope() -> String {
    "global".to_string()
}

pub(super) async fn upsert_structured_memory(
    State(state): State<AppState>,
    Json(body): Json<UpsertMemoryBody>,
) -> impl IntoResponse {
    if body.content.trim().is_empty() {
        return (StatusCode::BAD_REQUEST, Json(json!({ "error": "content is required" }))).into_response();
    }
    let now = chrono::Utc::now().timestamp_millis();
    let mem = StructuredMemory {
        id: body
            .id
            .filter(|s| !s.trim().is_empty())
            .unwrap_or_else(|| format!("mem-{}", &uuid::Uuid::new_v4().to_string()[..10])),
        folder: body.folder.trim().to_string(),
        scope: if body.scope == "project" { "project".to_string() } else { "global".to_string() },
        project_cwd: body.project_cwd.trim().to_string(),
        content: body.content.trim().to_string(),
        triggers: body.triggers,
        only_when_triggered: body.only_when_triggered,
        pinned: body.pinned,
        created_at: now,
        updated_at: now,
    };
    match state.engine.db.upsert_memory(&mem) {
        Ok(()) => Json(json!({ "ok": true, "memory": mem })).into_response(),
        Err(e) => (StatusCode::INTERNAL_SERVER_ERROR, Json(json!({ "error": e }))).into_response(),
    }
}

pub(super) async fn delete_structured_memory(
    State(state): State<AppState>,
    AxumPath(id): AxumPath<String>,
) -> impl IntoResponse {
    match state.engine.db.delete_memory(&id) {
        Ok(removed) => Json(json!({ "ok": true, "removed": removed })).into_response(),
        Err(e) => (StatusCode::INTERNAL_SERVER_ERROR, Json(json!({ "error": e }))).into_response(),
    }
}

pub(super) async fn get_goal(
    State(state): State<AppState>,
    Query(q): Query<SessionFilterQuery>,
) -> impl IntoResponse {
    match state.engine.get_goal(q.session_id.as_deref()).await {
        Ok(goal) => Json(json!({ "ok": true, "goal": goal })).into_response(),
        Err(e) => (StatusCode::BAD_REQUEST, Json(json!({ "error": e }))).into_response(),
    }
}

#[derive(Deserialize)]
pub(super) struct StartGoalBody {
    session_id: Option<String>,
    #[serde(flatten)]
    spec: GoalStartSpec,
}

pub(super) async fn start_goal(
    State(state): State<AppState>,
    Json(body): Json<StartGoalBody>,
) -> impl IntoResponse {
    match state.engine.start_goal(body.session_id.as_deref(), body.spec).await {
        Ok(goal) => Json(json!({ "ok": true, "goal": goal })).into_response(),
        Err(e) => (StatusCode::BAD_REQUEST, Json(json!({ "error": e }))).into_response(),
    }
}

#[derive(Deserialize, Default)]
pub(super) struct GoalSessionBody {
    session_id: Option<String>,
}

pub(super) async fn stop_goal(
    State(state): State<AppState>,
    body: Option<Json<GoalSessionBody>>,
) -> impl IntoResponse {
    let sid = body.and_then(|b| b.0.session_id);
    match state.engine.stop_goal(sid.as_deref()).await {
        Ok(()) => Json(json!({ "ok": true })).into_response(),
        Err(e) => (StatusCode::BAD_REQUEST, Json(json!({ "error": e }))).into_response(),
    }
}

pub(super) async fn resume_goal(
    State(state): State<AppState>,
    body: Option<Json<GoalSessionBody>>,
) -> impl IntoResponse {
    let sid = body.and_then(|b| b.0.session_id);
    match state.engine.resume_goal(sid.as_deref()).await {
        Ok(goal) => Json(json!({ "ok": true, "goal": goal })).into_response(),
        Err(e) => (StatusCode::BAD_REQUEST, Json(json!({ "error": e }))).into_response(),
    }
}

pub(super) async fn get_session_context(
    State(state): State<AppState>,
    Query(q): Query<SessionFilterQuery>,
) -> impl IntoResponse {
    match state.engine.get_session_context(q.session_id.as_deref()).await {
        Ok(val) => Json(val).into_response(),
        Err(e) => (StatusCode::BAD_REQUEST, Json(json!({ "error": e }))).into_response(),
    }
}

#[derive(Deserialize)]
pub(super) struct UpdateContextBody {
    session_id: Option<String>,
    summary: Option<String>,
    pinned_instructions: Option<String>,
    auto_compact_tokens: Option<Option<u64>>,
}

pub(super) async fn update_session_context(
    State(state): State<AppState>,
    Json(body): Json<UpdateContextBody>,
) -> impl IntoResponse {
    match state
        .engine
        .update_session_context(
            body.session_id.as_deref(),
            body.summary,
            body.pinned_instructions,
            body.auto_compact_tokens,
        )
        .await
    {
        Ok(()) => Json(json!({ "ok": true })).into_response(),
        Err(e) => (StatusCode::BAD_REQUEST, Json(json!({ "error": e }))).into_response(),
    }
}

pub(super) async fn get_usage_stats(
    State(state): State<AppState>,
    Query(q): Query<SessionFilterQuery>,
) -> impl IntoResponse {
    match state.engine.get_usage_stats(q.session_id.as_deref()).await {
        Ok((session, lifetime)) => Json(json!({ "ok": true, "session": session, "lifetime": lifetime })).into_response(),
        Err(e) => (StatusCode::INTERNAL_SERVER_ERROR, Json(json!({ "error": e }))).into_response(),
    }
}

pub(super) async fn get_repo_map(
    State(state): State<AppState>,
    Query(q): Query<SessionFilterQuery>,
) -> impl IntoResponse {
    let snap = state.engine.build_snapshot().await;
    let root = q
        .cwd
        .as_deref()
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .map(PathBuf::from)
        .unwrap_or_else(|| {
            if snap.cwd.is_empty() { state.paths.default_workspace() } else { PathBuf::from(&snap.cwd) }
        });
    let map = build_repo_map(&root, &root, 12_000);
    Json(json!({ "ok": true, "cwd": root.to_string_lossy(), "repo_map": map }))
}

pub(super) async fn get_mcp_tools(State(state): State<AppState>) -> impl IntoResponse {
    let snap = state.engine.build_snapshot().await;
    let cwd = if snap.cwd.is_empty() { None } else { Some(PathBuf::from(&snap.cwd)) };
    state.engine.mcp.ensure_loaded(cwd.as_deref()).await;
    Json(state.engine.mcp.status_report().await)
}

pub(super) async fn reload_mcp_tools(State(state): State<AppState>) -> impl IntoResponse {
    let snap = state.engine.build_snapshot().await;
    let cwd = if snap.cwd.is_empty() { None } else { Some(PathBuf::from(&snap.cwd)) };
    state.engine.mcp.reload(cwd.as_deref()).await;
    Json(state.engine.mcp.status_report().await)
}

pub(super) async fn get_hooks(
    State(state): State<AppState>,
    Query(q): Query<SessionFilterQuery>,
) -> impl IntoResponse {
    let snap = state.engine.build_snapshot().await;
    let cwd = q
        .cwd
        .as_deref()
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .map(PathBuf::from)
        .unwrap_or_else(|| {
            if snap.cwd.is_empty() { state.paths.default_workspace() } else { PathBuf::from(&snap.cwd) }
        });
    Json(json!({ "ok": true, "hooks": load_hooks(&state.paths, &cwd) }))
}

pub(super) async fn get_search_config(State(state): State<AppState>) -> impl IntoResponse {
    let cfg = SearchProvidersConfig::load(&state.paths);
    Json(json!({ "ok": true, "providers": cfg.masked_view() }))
}

#[derive(Deserialize)]
pub(super) struct UpdateSearchConfigBody {
    exa_key: Option<String>,
    tavily_key: Option<String>,
    brave_key: Option<String>,
    serper_key: Option<String>,
    jina_key: Option<String>,
    firecrawl_key: Option<String>,
    linkup_key: Option<String>,
}

pub(super) async fn update_search_config(
    State(state): State<AppState>,
    Json(body): Json<UpdateSearchConfigBody>,
) -> impl IntoResponse {
    let mut cfg = SearchProvidersConfig::load(&state.paths);
    if let Some(v) = body.exa_key { cfg.exa_key = v.trim().to_string(); }
    if let Some(v) = body.tavily_key { cfg.tavily_key = v.trim().to_string(); }
    if let Some(v) = body.brave_key { cfg.brave_key = v.trim().to_string(); }
    if let Some(v) = body.serper_key { cfg.serper_key = v.trim().to_string(); }
    if let Some(v) = body.jina_key { cfg.jina_key = v.trim().to_string(); }
    if let Some(v) = body.firecrawl_key { cfg.firecrawl_key = v.trim().to_string(); }
    if let Some(v) = body.linkup_key { cfg.linkup_key = v.trim().to_string(); }
    match cfg.save(&state.paths) {
        Ok(()) => Json(json!({ "ok": true, "providers": cfg.masked_view() })).into_response(),
        Err(e) => (StatusCode::INTERNAL_SERVER_ERROR, Json(json!({ "error": e }))).into_response(),
    }
}

pub(super) async fn list_automations(State(state): State<AppState>) -> impl IntoResponse {
    match state.engine.db.list_automations() {
        Ok(list) => Json(json!({ "ok": true, "automations": list })).into_response(),
        Err(e) => (StatusCode::INTERNAL_SERVER_ERROR, Json(json!({ "error": e }))).into_response(),
    }
}

pub(super) async fn create_automation_route(
    State(state): State<AppState>,
    Json(body): Json<CreateAutomationSpec>,
) -> impl IntoResponse {
    let default_cwd = state.paths.default_workspace().to_string_lossy().to_string();
    match create_automation(&state.engine.db, &default_cwd, body) {
        Ok(rec) => Json(json!({ "ok": true, "automation": rec })).into_response(),
        Err(e) => (StatusCode::BAD_REQUEST, Json(json!({ "error": e }))).into_response(),
    }
}

#[derive(Deserialize)]
pub(super) struct ToggleBody {
    enabled: bool,
}

pub(super) async fn toggle_automation_route(
    State(state): State<AppState>,
    AxumPath(id): AxumPath<String>,
    Json(body): Json<ToggleBody>,
) -> impl IntoResponse {
    match state.engine.db.set_automation_enabled(&id, body.enabled) {
        Ok(updated) => Json(json!({ "ok": true, "updated": updated })).into_response(),
        Err(e) => (StatusCode::INTERNAL_SERVER_ERROR, Json(json!({ "error": e }))).into_response(),
    }
}

pub(super) async fn delete_automation_route(
    State(state): State<AppState>,
    AxumPath(id): AxumPath<String>,
) -> impl IntoResponse {
    match state.engine.db.delete_automation(&id) {
        Ok(deleted) => Json(json!({ "ok": true, "deleted": deleted })).into_response(),
        Err(e) => (StatusCode::INTERNAL_SERVER_ERROR, Json(json!({ "error": e }))).into_response(),
    }
}

pub(super) async fn get_telegram_config(State(state): State<AppState>) -> impl IntoResponse {
    let cfg = TelegramBotConfig::load(&state.paths);
    Json(json!({ "ok": true, "telegram": cfg.masked_view() }))
}

#[derive(Deserialize)]
pub(super) struct UpdateTelegramBody {
    enabled: Option<bool>,
    bot_token: Option<String>,
    allowed_chat_ids: Option<Vec<i64>>,
    default_cwd: Option<String>,
}

pub(super) async fn update_telegram_config(
    State(state): State<AppState>,
    Json(body): Json<UpdateTelegramBody>,
) -> impl IntoResponse {
    let mut cfg = TelegramBotConfig::load(&state.paths);
    if let Some(en) = body.enabled { cfg.enabled = en; }
    if let Some(tok) = body.bot_token {
        if !tok.trim().is_empty() { cfg.bot_token = tok.trim().to_string(); }
    }
    if let Some(ids) = body.allowed_chat_ids { cfg.allowed_chat_ids = ids; }
    if let Some(cwd) = body.default_cwd { cfg.default_cwd = cwd.trim().to_string(); }
    match cfg.save(&state.paths) {
        Ok(()) => Json(json!({ "ok": true, "telegram": cfg.masked_view() })).into_response(),
        Err(e) => (StatusCode::INTERNAL_SERVER_ERROR, Json(json!({ "error": e }))).into_response(),
    }
}

pub(super) async fn get_request_log(State(state): State<AppState>) -> impl IntoResponse {
    match state.engine.db.list_recent_usage(50) {
        Ok(entries) => Json(json!({ "ok": true, "requests": entries })).into_response(),
        Err(e) => (StatusCode::INTERNAL_SERVER_ERROR, Json(json!({ "error": e }))).into_response(),
    }
}

pub(super) async fn get_device_bridge_status(State(state): State<AppState>) -> impl IntoResponse {
    let count = state.engine.device_bridge.connected_count();
    Json(json!({ "ok": true, "connected": count > 0, "connected_clients": count }))
}

pub(super) async fn get_context_breakdown(
    State(state): State<AppState>,
    Query(q): Query<SessionFilterQuery>,
) -> impl IntoResponse {
    let snap = state.engine.build_snapshot().await;
    let sid = q
        .session_id
        .as_deref()
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .map(String::from)
        .or_else(|| snap.session_id.clone());

    let mut user_chars = 0usize;
    let mut assistant_chars = 0usize;
    let mut thought_chars = 0usize;
    let mut tool_input_chars = 0usize;
    let mut tool_output_chars = 0usize;
    let mut largest_tools: Vec<(String, usize)> = Vec::new();

    if let Some(ref session_id) = sid {
        if let Ok(msgs) = state.engine.db.load_messages(session_id) {
            for m in msgs {
                match m.role.as_str() {
                    "user" => user_chars += m.text.len(),
                    _ => {
                        assistant_chars += m.text.len();
                        thought_chars += m.thought.len();
                        for t in m.tools {
                            tool_input_chars += t.raw_input.len();
                            tool_output_chars += t.raw_output.len();
                            if t.raw_output.len() >= 800 {
                                largest_tools.push((t.title.if_empty_or(&t.name), t.raw_output.len() / 4));
                            }
                        }
                    }
                }
            }
        }
    }
    largest_tools.sort_by(|a, b| b.1.cmp(&a.1));
    largest_tools.truncate(5);

    let ctx_ctx = state.engine.get_session_context(sid.as_deref()).await.ok();
    let pinned_chars = ctx_ctx
        .as_ref()
        .and_then(|v| v.get("pinned_instructions").and_then(|s| s.as_str()))
        .map(|s| s.len())
        .unwrap_or(0);
    let summary_chars = ctx_ctx
        .as_ref()
        .and_then(|v| v.get("summary").and_then(|s| s.as_str()))
        .map(|s| s.len())
        .unwrap_or(0);
    let system_base_tokens = 1400usize;
    let instructions_tokens = (pinned_chars + summary_chars) / 4;
    let user_tokens = user_chars / 4;
    let assistant_tokens = (assistant_chars + thought_chars) / 4;
    let tool_tokens = (tool_input_chars + tool_output_chars) / 4;
    let total_est = system_base_tokens + instructions_tokens + user_tokens + assistant_tokens + tool_tokens;
    let limit = snap.context_usage.as_ref().map(|c| c.size as usize).unwrap_or(200_000);

    let mut hints: Vec<String> = Vec::new();
    if limit > 0 && total_est * 100 >= limit * 80 {
        hints.push("Context is above 80% — run /compact to reclaim space.".to_string());
    }
    if tool_tokens >= 1500 && total_est > 0 && tool_tokens * 100 >= total_est * 35 {
        hints.push("Tool outputs use over 35% of context — /compact will trim old command outputs.".to_string());
    }

    Json(json!({
        "ok": true,
        "used": snap.context_usage.as_ref().map(|c| c.used).unwrap_or(total_est as u64),
        "limit": limit,
        "slices": [
            { "label": "System & Tools", "tokens": system_base_tokens },
            { "label": "Pinned & Summary", "tokens": instructions_tokens },
            { "label": "User Messages", "tokens": user_tokens },
            { "label": "Assistant & Thinking", "tokens": assistant_tokens },
            { "label": "Tool Results", "tokens": tool_tokens }
        ],
        "largest_tools": largest_tools.into_iter().map(|(name, tokens)| json!({ "name": name, "tokens": tokens })).collect::<Vec<_>>(),
        "hints": hints
    }))
}

trait StrFallback {
    fn if_empty_or(&self, fallback: &str) -> String;
}

impl StrFallback for String {
    fn if_empty_or(&self, fallback: &str) -> String {
        if self.trim().is_empty() { fallback.to_string() } else { self.clone() }
    }
}

struct LinuxToolSpec {
    id: &'static str,
    bin: &'static str,
    alt_bin: Option<&'static str>,
    display_name: &'static str,
    description: &'static str,
    pkg_manager: &'static str, // "apt" | "npm"
    package_name: &'static str,
    alt_package: Option<&'static str>,
    recommended: bool,
}

const LINUX_TOOLS_CATALOG: &[LinuxToolSpec] = &[
    LinuxToolSpec { id: "git", bin: "git", alt_bin: None, display_name: "git", description: "Version control & repo sync", pkg_manager: "apt", package_name: "git", alt_package: None, recommended: true },
    LinuxToolSpec { id: "rg", bin: "rg", alt_bin: None, display_name: "ripgrep (rg)", description: "Ultra-fast codebase text search", pkg_manager: "apt", package_name: "ripgrep", alt_package: None, recommended: true },
    LinuxToolSpec { id: "fd", bin: "fd", alt_bin: Some("fdfind"), display_name: "fd", description: "Fast project file finder", pkg_manager: "apt", package_name: "fd-find", alt_package: None, recommended: true },
    LinuxToolSpec { id: "jq", bin: "jq", alt_bin: None, display_name: "jq", description: "JSON processor for scripts & APIs", pkg_manager: "apt", package_name: "jq", alt_package: None, recommended: true },
    LinuxToolSpec { id: "curl", bin: "curl", alt_bin: None, display_name: "curl", description: "HTTP client & downloads", pkg_manager: "apt", package_name: "curl", alt_package: None, recommended: true },
    LinuxToolSpec { id: "python3", bin: "python3", alt_bin: None, display_name: "python3", description: "Python runtime & scripting", pkg_manager: "apt", package_name: "python3", alt_package: None, recommended: true },
    LinuxToolSpec { id: "sqlite3", bin: "sqlite3", alt_bin: None, display_name: "sqlite3", description: "SQLite CLI for DB inspection", pkg_manager: "apt", package_name: "sqlite3", alt_package: None, recommended: true },
    LinuxToolSpec { id: "node", bin: "node", alt_bin: None, display_name: "Node.js", description: "JavaScript runtime & npm tooling", pkg_manager: "apt", package_name: "nodejs", alt_package: None, recommended: true },
    LinuxToolSpec { id: "npm", bin: "npm", alt_bin: None, display_name: "npm", description: "Node package manager", pkg_manager: "apt", package_name: "npm", alt_package: None, recommended: true },
    LinuxToolSpec { id: "cargo", bin: "cargo", alt_bin: None, display_name: "cargo", description: "Rust toolchain & package manager", pkg_manager: "apt", package_name: "cargo", alt_package: None, recommended: true },
    LinuxToolSpec { id: "build-essential", bin: "gcc", alt_bin: Some("make"), display_name: "build-essential", description: "GCC, make & native C/C++ headers", pkg_manager: "apt", package_name: "build-essential", alt_package: None, recommended: true },
    LinuxToolSpec { id: "openssh", bin: "ssh", alt_bin: None, display_name: "OpenSSH Client", description: "Remote SSH workspace connections", pkg_manager: "apt", package_name: "openssh-client", alt_package: None, recommended: true },
    LinuxToolSpec { id: "gh", bin: "gh", alt_bin: None, display_name: "GitHub CLI (gh)", description: "PRs, issues & GitHub workflow CLI", pkg_manager: "apt", package_name: "gh", alt_package: None, recommended: false },
    LinuxToolSpec { id: "tmux", bin: "tmux", alt_bin: None, display_name: "tmux", description: "Persistent terminal multiplexer", pkg_manager: "apt", package_name: "tmux", alt_package: None, recommended: false },
    LinuxToolSpec { id: "blood-browser", bin: "blood-browser", alt_bin: None, display_name: "Blood Browser", description: "26 MB single-file headless browser for AI agents (HTML, Markdown, JS, screenshots, MCP)", pkg_manager: "blood-browser", package_name: "blood-browser", alt_package: None, recommended: true },
    LinuxToolSpec { id: "chromium", bin: "chromium", alt_bin: Some("chromium-browser"), display_name: "Chromium", description: "Headless browser DOM & screenshots (heavy apt package)", pkg_manager: "apt", package_name: "chromium", alt_package: Some("chromium-browser"), recommended: false },
    LinuxToolSpec { id: "playwright", bin: "playwright", alt_bin: None, display_name: "Playwright", description: "Headless browser JS automation", pkg_manager: "npm", package_name: "playwright", alt_package: None, recommended: false },
];

#[derive(Deserialize, Default)]
pub(super) struct EnvDoctorQuery {
    #[serde(default)]
    check_updates: bool,
}

fn find_bin_path(bin: &str, alt: Option<&str>) -> String {
    let mut dirs: Vec<PathBuf> = vec![
        PathBuf::from("/root/.cargo/bin"),
        PathBuf::from("/usr/local/sbin"),
        PathBuf::from("/usr/local/bin"),
        PathBuf::from("/usr/sbin"),
        PathBuf::from("/usr/bin"),
        PathBuf::from("/sbin"),
        PathBuf::from("/bin"),
    ];
    if let Ok(path_env) = std::env::var("PATH") {
        for seg in path_env.split(':') {
            if !seg.is_empty() {
                let p = PathBuf::from(seg);
                if !dirs.contains(&p) {
                    dirs.push(p);
                }
            }
        }
    }
    let probe = |name: &str| -> Option<String> {
        for dir in &dirs {
            let candidate = dir.join(name);
            if candidate.is_file() {
                return Some(candidate.to_string_lossy().to_string());
            }
        }
        None
    };
    if let Some(p) = probe(bin) {
        return p;
    }
    if let Some(a) = alt {
        if let Some(p) = probe(a) {
            return p;
        }
    }
    String::new()
}

fn batch_dpkg_installed_versions(pkgs: &[&str]) -> std::collections::HashMap<String, String> {
    let mut map = std::collections::HashMap::new();
    if pkgs.is_empty() {
        return map;
    }
    let out = std::process::Command::new("dpkg-query")
        .arg("-W")
        .arg("-f=${Package}\t${Status}\t${Version}\n")
        .args(pkgs)
        .output()
        .ok();
    let Some(o) = out else { return map; };
    for line in String::from_utf8_lossy(&o.stdout).lines() {
        let mut parts = line.split('\t');
        let pkg = parts.next().unwrap_or("").trim();
        let status = parts.next().unwrap_or("").trim();
        let ver = parts.next().unwrap_or("").trim();
        if !pkg.is_empty() && status.contains("installed") && !ver.is_empty() {
            map.insert(pkg.to_string(), ver.to_string());
        }
    }
    map
}

fn batch_apt_policy_versions(pkgs: &[&str]) -> std::collections::HashMap<String, (String, String)> {
    let mut map = std::collections::HashMap::new();
    if pkgs.is_empty() {
        return map;
    }
    let out = std::process::Command::new("apt-cache")
        .arg("policy")
        .args(pkgs)
        .output()
        .ok();
    let Some(o) = out else { return map; };
    let mut current_pkg = String::new();
    let mut cur_inst = String::new();
    let mut cur_cand = String::new();

    let flush = |m: &mut std::collections::HashMap<String, (String, String)>, pkg: &str, inst: &str, cand: &str| {
        if !pkg.is_empty() {
            m.insert(pkg.to_string(), (inst.to_string(), cand.to_string()));
        }
    };

    for line in String::from_utf8_lossy(&o.stdout).lines() {
        if !line.starts_with(' ') && line.ends_with(':') {
            flush(&mut map, &current_pkg, &cur_inst, &cur_cand);
            current_pkg = line.trim_end_matches(':').trim().to_string();
            cur_inst.clear();
            cur_cand.clear();
            continue;
        }
        let trimmed = line.trim();
        if let Some(rest) = trimmed.strip_prefix("Installed:") {
            let v = rest.trim();
            if v != "(none)" {
                cur_inst = v.to_string();
            }
        } else if let Some(rest) = trimmed.strip_prefix("Candidate:") {
            let v = rest.trim();
            if v != "(none)" {
                cur_cand = v.to_string();
            }
        }
    }
    flush(&mut map, &current_pkg, &cur_inst, &cur_cand);
    map
}

pub(super) async fn get_env_doctor(
    State(state): State<AppState>,
    Query(q): Query<EnvDoctorQuery>,
) -> impl IntoResponse {
    let check_updates = q.check_updates;
    let container_name = state.container_name.clone();
    let payload = tokio::task::spawn_blocking(move || {
        let mut all_apt_pkgs: Vec<&str> = Vec::new();
        for spec in LINUX_TOOLS_CATALOG {
            if spec.pkg_manager == "apt" {
                all_apt_pkgs.push(spec.package_name);
                if let Some(alt) = spec.alt_package {
                    all_apt_pkgs.push(alt);
                }
            }
        }

        let (dpkg_map, policy_map) = if check_updates {
            let _ = std::process::Command::new("sh")
                .args(["-lc", "timeout 20 env DEBIAN_FRONTEND=noninteractive apt-get update -qq 2>/dev/null || true"])
                .output();
            (
                batch_dpkg_installed_versions(&all_apt_pkgs),
                batch_apt_policy_versions(&all_apt_pkgs),
            )
        } else {
            (
                batch_dpkg_installed_versions(&all_apt_pkgs),
                std::collections::HashMap::new(),
            )
        };

        let clean_ver = |v: &str| -> String {
            let s = v.split(':').last().unwrap_or(v);
            s.split('+').next().unwrap_or(s).split('-').next().unwrap_or(s).to_string()
        };

        let mut checks = Vec::with_capacity(LINUX_TOOLS_CATALOG.len());
        for spec in LINUX_TOOLS_CATALOG {
            let path = find_bin_path(spec.bin, spec.alt_bin);
            let mut installed = !path.is_empty();
            let mut inst_ver = String::new();
            let mut cand_ver = String::new();
            let mut has_update = false;

            if spec.pkg_manager == "apt" {
                if let Some((i, c)) = policy_map.get(spec.package_name).or_else(|| spec.alt_package.and_then(|a| policy_map.get(a))) {
                    inst_ver = i.clone();
                    cand_ver = c.clone();
                    has_update = !inst_ver.is_empty() && !cand_ver.is_empty() && inst_ver != cand_ver;
                } else if let Some(v) = dpkg_map.get(spec.package_name).or_else(|| spec.alt_package.and_then(|a| dpkg_map.get(a))) {
                    inst_ver = v.clone();
                }
                if !installed && !inst_ver.is_empty() {
                    installed = true;
                }
            } else if spec.pkg_manager == "npm" && installed && check_updates {
                if let Ok(o) = std::process::Command::new("sh")
                    .args(["-lc", &format!("timeout 8 npm view {} version 2>/dev/null || true", spec.package_name)])
                    .output()
                {
                    let latest = String::from_utf8_lossy(&o.stdout).trim().to_string();
                    if !latest.is_empty() {
                        cand_ver = latest;
                    }
                }
            } else if spec.pkg_manager == "blood-browser" {
                if installed {
                    if let Ok(o) = std::process::Command::new("sh")
                        .args(["-lc", &format!("timeout 4 '{}' version 2>/dev/null || true", path)])
                        .output()
                    {
                        let raw = String::from_utf8_lossy(&o.stdout);
                        if let Some(tok) = raw
                            .split_whitespace()
                            .find(|s| s.chars().any(|c| c.is_ascii_digit()))
                        {
                            inst_ver = tok.trim_start_matches('v').to_string();
                        }
                    }
                }
                if check_updates {
                    if let Ok(o) = std::process::Command::new("sh")
                        .args(["-lc", "curl -fsSL --max-time 6 -H 'User-Agent: SevensinsCode' https://api.github.com/repos/context-dot-dev/blood-browser/releases/latest 2>/dev/null || true"])
                        .output()
                    {
                        if let Ok(val) = serde_json::from_slice::<serde_json::Value>(&o.stdout) {
                            if let Some(tag) = val.get("tag_name").and_then(|v| v.as_str()) {
                                cand_ver = tag.trim().trim_start_matches('v').to_string();
                                has_update = installed && !inst_ver.is_empty() && !cand_ver.is_empty() && inst_ver != cand_ver;
                            }
                        }
                    }
                }
            }

            checks.push(json!({
                "id": spec.id,
                "name": spec.display_name,
                "description": spec.description,
                "pkg_manager": spec.pkg_manager,
                "package_name": spec.package_name,
                "recommended": spec.recommended,
                "installed": installed,
                "path": path,
                "installed_version": if inst_ver.is_empty() { String::new() } else { clean_ver(&inst_ver) },
                "candidate_version": if cand_ver.is_empty() { String::new() } else { clean_ver(&cand_ver) },
                "has_update": has_update
            }));
        }
        let os_pretty = std::fs::read_to_string("/etc/os-release")
            .ok()
            .and_then(|s| {
                s.lines()
                    .find(|l| l.starts_with("PRETTY_NAME="))
                    .map(|l| l.trim_start_matches("PRETTY_NAME=").trim_matches('"').to_string())
            })
            .unwrap_or_else(|| "Linux".to_string());
        json!({
            "ok": true,
            "container": container_name,
            "os": os_pretty,
            "arch": std::env::consts::ARCH,
            "checked_updates": check_updates,
            "tools": checks
        })
    })
    .await
    .unwrap_or_else(|_| json!({ "ok": false, "tools": [] }));

    Json(payload)
}

#[derive(Deserialize)]
pub(super) struct EnvToolActionBody {
    tool_id: String,
    action: String, // "install" | "update" | "uninstall"
}

pub(super) async fn run_env_tool_action(
    State(state): State<AppState>,
    Json(body): Json<EnvToolActionBody>,
) -> impl IntoResponse {
    let Some(spec) = LINUX_TOOLS_CATALOG.iter().find(|s| s.id == body.tool_id) else {
        return (StatusCode::BAD_REQUEST, Json(json!({ "error": format!("Unknown tool '{}'", body.tool_id) }))).into_response();
    };
    let action = match body.action.as_str() {
        "install" | "update" | "uninstall" => body.action.clone(),
        _ => return (StatusCode::BAD_REQUEST, Json(json!({ "error": "Invalid action" }))).into_response(),
    };

    let init_job = super::ToolJobState {
        tool_id: spec.id.to_string(),
        action: action.clone(),
        status: "running".to_string(),
        phase: match action.as_str() {
            "uninstall" => "Removing package…".to_string(),
            "update" => "Fetching package update…".to_string(),
            _ => "Preparing install…".to_string(),
        },
        progress: 0.08,
        log: String::new(),
        error: None,
    };
    {
        let mut guard = state.tool_jobs.lock().unwrap();
        if let Some(existing) = guard.get(spec.id) {
            if existing.status == "running" {
                return Json(json!({ "ok": true, "job": existing })).into_response();
            }
        }
        guard.insert(spec.id.to_string(), init_job.clone());
    }

    let jobs_arc = std::sync::Arc::clone(&state.tool_jobs);
    let pkg_lock = std::sync::Arc::clone(&state.pkg_lock);
    let tool_id = spec.id.to_string();
    let pkg_mgr = spec.pkg_manager.to_string();
    let pkg_name = spec.package_name.to_string();
    let alt_pkg = spec.alt_package.map(String::from);

    tokio::spawn(async move {
        let _apt_guard = if pkg_mgr == "apt" {
            if pkg_lock.try_lock().is_err() {
                if let Ok(mut g) = jobs_arc.lock() {
                    if let Some(j) = g.get_mut(&tool_id) {
                        j.phase = "Queued (waiting for previous apt job)…".to_string();
                        j.progress = 0.04;
                    }
                }
            }
            let guard = pkg_lock.lock().await;
            if let Ok(mut g) = jobs_arc.lock() {
                if let Some(j) = g.get_mut(&tool_id) {
                    j.phase = match action.as_str() {
                        "uninstall" => "Removing package…".to_string(),
                        "update" => "Fetching package update…".to_string(),
                        _ => "Preparing install…".to_string(),
                    };
                    j.progress = j.progress.max(0.12);
                }
            }
            Some(guard)
        } else {
            None
        };

        let apt_opts = "-o DPkg::Lock::Timeout=120";
        let apt_update_if_stale = format!(
            "( [ -f /var/lib/apt/periodic/update-success-stamp ] && [ $(( $(date +%s) - $(stat -c %Y /var/lib/apt/periodic/update-success-stamp) )) -lt 300 ] ) || \
             ( [ -d /var/lib/apt/lists ] && [ -n \"$(find /var/lib/apt/lists -maxdepth 1 -type f -mmin -5 2>/dev/null | head -n1)\" ] ) || \
             DEBIAN_FRONTEND=noninteractive apt-get {apt_opts} update -qq 2>&1"
        );

        let cmd_str = match (pkg_mgr.as_str(), action.as_str()) {
            ("apt", "uninstall") => {
                if let Some(alt) = &alt_pkg {
                    format!("DEBIAN_FRONTEND=noninteractive apt-get {apt_opts} remove -y {pkg_name} {alt} 2>&1 || DEBIAN_FRONTEND=noninteractive apt-get {apt_opts} remove -y {pkg_name} 2>&1")
                } else {
                    format!("DEBIAN_FRONTEND=noninteractive apt-get {apt_opts} remove -y {pkg_name} 2>&1")
                }
            }
            ("apt", "update") => {
                format!("DEBIAN_FRONTEND=noninteractive apt-get {apt_opts} update -qq 2>&1 && DEBIAN_FRONTEND=noninteractive apt-get {apt_opts} install -y --only-upgrade {pkg_name} 2>&1")
            }
            ("apt", _) => {
                if let Some(alt) = &alt_pkg {
                    format!("{apt_update_if_stale} && (DEBIAN_FRONTEND=noninteractive apt-get {apt_opts} install -y {pkg_name} 2>&1 || DEBIAN_FRONTEND=noninteractive apt-get {apt_opts} install -y {alt} 2>&1)")
                } else {
                    format!("{apt_update_if_stale} && DEBIAN_FRONTEND=noninteractive apt-get {apt_opts} install -y {pkg_name} 2>&1")
                }
            }
            ("npm", "uninstall") => format!("npm uninstall -g {pkg_name} 2>&1"),
            ("npm", "update") => format!("npm install -g {pkg_name}@latest 2>&1"),
            ("npm", _) => format!("npm install -g {pkg_name} 2>&1"),
            ("blood-browser", "uninstall") => {
                "rm -f /usr/local/bin/blood-browser /usr/local/bin/.blood-browser-installer \"$HOME/.local/bin/blood-browser\" \"$HOME/.local/bin/.blood-browser-installer\" && echo 'Removed blood-browser'".to_string()
            }
            ("blood-browser", _) => {
                "curl -fsSL https://raw.githubusercontent.com/context-dot-dev/blood-browser/main/install.sh | sh -s -- --prefix /usr/local --update-mode off 2>&1".to_string()
            }
            _ => format!("echo 'Unsupported manager' && exit 1"),
        };

        use tokio::io::{AsyncBufReadExt, BufReader};
        let mut child = match tokio::process::Command::new("sh")
            .args(["-lc", &cmd_str])
            .stdout(std::process::Stdio::piped())
            .stderr(std::process::Stdio::piped())
            .spawn()
        {
            Ok(c) => c,
            Err(e) => {
                if let Ok(mut g) = jobs_arc.lock() {
                    if let Some(j) = g.get_mut(&tool_id) {
                        j.status = "error".to_string();
                        j.phase = "Failed to spawn command".to_string();
                        j.error = Some(e.to_string());
                    }
                }
                return;
            }
        };

        if let Some(stdout) = child.stdout.take() {
            let mut reader = BufReader::new(stdout).lines();
            while let Ok(Some(line)) = reader.next_line().await {
                let low = line.to_ascii_lowercase();
                if let Ok(mut g) = jobs_arc.lock() {
                    if let Some(j) = g.get_mut(&tool_id) {
                        if !j.log.is_empty() {
                            j.log.push('\n');
                        }
                        j.log.push_str(&line);
                        if j.log.len() > 6000 {
                            let mut cut = j.log.len() - 4000;
                            while cut < j.log.len() && !j.log.is_char_boundary(cut) {
                                cut += 1;
                            }
                            j.log.drain(..cut);
                        }
                        if low.contains("hit:") || low.contains("get:") || low.contains("fetching") {
                            j.phase = "Downloading packages…".to_string();
                            j.progress = j.progress.max(0.35);
                        } else if low.contains("unpacking") || low.contains("extracting") || low.contains("removing") {
                            j.phase = if action == "uninstall" { "Removing files…".to_string() } else { "Unpacking…".to_string() };
                            j.progress = j.progress.max(0.65);
                        } else if low.contains("setting up") || low.contains("processing triggers") || low.contains("added ") {
                            j.phase = "Configuring…".to_string();
                            j.progress = j.progress.max(0.88);
                        }
                    }
                }
            }
        }

        let status = child.wait().await;
        if let Ok(mut g) = jobs_arc.lock() {
            if let Some(j) = g.get_mut(&tool_id) {
                match status {
                    Ok(s) if s.success() => {
                        j.status = "done".to_string();
                        j.phase = match action.as_str() {
                            "uninstall" => "Uninstalled".to_string(),
                            "update" => "Updated".to_string(),
                            _ => "Installed".to_string(),
                        };
                        j.progress = 1.0;
                    }
                    Ok(s) => {
                        j.status = "error".to_string();
                        j.phase = format!("Exited with code {}", s.code().unwrap_or(-1));
                        j.error = Some(j.phase.clone());
                    }
                    Err(e) => {
                        j.status = "error".to_string();
                        j.phase = "Execution error".to_string();
                        j.error = Some(e.to_string());
                    }
                }
            }
        }
    });

    Json(json!({ "ok": true, "job": init_job })).into_response()
}

pub(super) async fn get_env_tool_jobs(State(state): State<AppState>) -> impl IntoResponse {
    let jobs: Vec<super::ToolJobState> = state
        .tool_jobs
        .lock()
        .unwrap()
        .values()
        .cloned()
        .collect();
    Json(json!({ "ok": true, "jobs": jobs }))
}

#[derive(Deserialize)]
pub(super) struct ImprovePromptBody {
    prompt: String,
    mode: Option<String>,
}

pub(super) async fn improve_prompt_route(
    State(state): State<AppState>,
    Json(body): Json<ImprovePromptBody>,
) -> impl IntoResponse {
    match state.engine.improve_prompt(&body.prompt, body.mode.as_deref()).await {
        Ok(improved) => Json(json!({ "ok": true, "improved": improved })).into_response(),
        Err(e) => (StatusCode::BAD_REQUEST, Json(json!({ "error": e }))).into_response(),
    }
}

#[derive(Deserialize)]
pub(super) struct ConfigFileQuery {
    target: Option<String>,
}

async fn resolve_config_target(state: &AppState, target: &str) -> (PathBuf, &'static str) {
    match target {
        "agents" => {
            let cwd = state.engine.active_cwd().await;
            (PathBuf::from(cwd).join("AGENTS.md"), "# AGENTS.md\n\nProject instructions for SevensinsCode.\n")
        }
        "mcp" => (
            state.paths.data_dir.join("mcp.json"),
            "{\n  \"mcpServers\": {}\n}\n",
        ),
        _ => (
            state.paths.data_dir.join("sevensinscode.json"),
            "{\n  \"version\": 1,\n  \"caveman\": \"off\",\n  \"default_mode\": \"code\",\n  \"browser_headless\": true\n}\n",
        ),
    }
}

pub(super) async fn get_config_file(
    State(state): State<AppState>,
    Query(q): Query<ConfigFileQuery>,
) -> impl IntoResponse {
    let target = q.target.as_deref().unwrap_or("sevensinscode");
    let (path, template) = resolve_config_target(&state, target).await;
    let exists = path.is_file();
    let content = std::fs::read_to_string(&path).unwrap_or_else(|_| template.to_string());
    Json(json!({
        "ok": true,
        "target": target,
        "path": path.to_string_lossy(),
        "exists": exists,
        "content": content
    }))
}

pub(super) async fn delete_config_file(
    State(state): State<AppState>,
    Query(q): Query<ConfigFileQuery>,
) -> impl IntoResponse {
    let target = q.target.as_deref().unwrap_or("sevensinscode");
    let (path, _) = resolve_config_target(&state, target).await;
    match std::fs::remove_file(&path) {
        Ok(()) => Json(json!({ "ok": true, "path": path.to_string_lossy() })).into_response(),
        Err(e) if e.kind() == std::io::ErrorKind::NotFound => {
            Json(json!({ "ok": true, "path": path.to_string_lossy() })).into_response()
        }
        Err(e) => (StatusCode::INTERNAL_SERVER_ERROR, Json(json!({ "error": e.to_string() }))).into_response(),
    }
}

#[derive(Deserialize)]
pub(super) struct SaveConfigFileBody {
    target: String,
    content: String,
}

pub(super) async fn save_config_file(
    State(state): State<AppState>,
    Json(body): Json<SaveConfigFileBody>,
) -> impl IntoResponse {
    let (path, _) = resolve_config_target(&state, &body.target).await;
    if body.target != "agents" {
        if let Err(e) = serde_json::from_str::<serde_json::Value>(&body.content) {
            return (
                StatusCode::BAD_REQUEST,
                Json(json!({ "error": format!("Invalid JSON: {e}") })),
            )
                .into_response();
        }
    }
    if let Some(parent) = path.parent() {
        let _ = std::fs::create_dir_all(parent);
    }
    match crate::config::atomic_write(&path, body.content.as_bytes(), 0o600) {
        Ok(()) => Json(json!({ "ok": true, "path": path.to_string_lossy() })).into_response(),
        Err(e) => (StatusCode::INTERNAL_SERVER_ERROR, Json(json!({ "error": e.to_string() }))).into_response(),
    }
}
