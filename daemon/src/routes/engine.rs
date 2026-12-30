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

pub(super) async fn get_env_doctor(State(state): State<AppState>) -> impl IntoResponse {
    let tools = [
        ("git", "Version control"),
        ("rg", "Fast code search (ripgrep)"),
        ("fd", "Fast file finder"),
        ("jq", "JSON processor"),
        ("curl", "HTTP client"),
        ("python3", "Python runtime"),
        ("node", "Node.js runtime"),
        ("npm", "Node package manager"),
        ("cargo", "Rust toolchain"),
        ("sqlite3", "SQLite CLI"),
        ("chromium", "Headless browser (DOM & screenshots)"),
        ("playwright", "Playwright browser automation"),
    ];
    let mut checks = Vec::new();
    for (bin, desc) in tools {
        let out = std::process::Command::new("sh")
            .args(["-lc", &format!("command -v {bin} 2>/dev/null || true")])
            .output();
        let path = out
            .ok()
            .map(|o| String::from_utf8_lossy(&o.stdout).trim().to_string())
            .unwrap_or_default();
        checks.push(json!({
            "name": bin,
            "description": desc,
            "installed": !path.is_empty(),
            "path": path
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
    Json(json!({
        "ok": true,
        "container": state.container_name,
        "os": os_pretty,
        "arch": std::env::consts::ARCH,
        "tools": checks
    }))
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
