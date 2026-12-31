use super::AppState;
use crate::config::{load_daemon_prefs, save_daemon_prefs};
use crate::types::AttachmentRef;
use axum::extract::State;
use axum::http::StatusCode;
use axum::response::IntoResponse;
use axum::Json;
use serde::Deserialize;
use serde_json::json;

pub(super) async fn get_state(State(state): State<AppState>) -> impl IntoResponse {
    Json(state.engine.build_snapshot().await)
}

#[derive(Deserialize)]
pub(super) struct AutoApproveBody {
    enabled: bool,
}

pub(super) async fn set_auto_approve(
    State(state): State<AppState>,
    Json(body): Json<AutoApproveBody>,
) -> impl IntoResponse {
    let mut prefs = load_daemon_prefs(&state.paths);
    prefs.auto_approve = body.enabled;
    let _ = save_daemon_prefs(&state.paths, &prefs);
    state.engine.set_auto_approve(body.enabled);
    state.engine.broadcast_state().await;
    Json(json!({ "ok": true }))
}

pub(super) async fn list_sessions(State(state): State<AppState>) -> impl IntoResponse {
    match state.engine.list_sessions().await {
        Ok(sessions) => {
            state.engine.broadcast_state().await;
            Json(json!({ "sessions": sessions })).into_response()
        }
        Err(e) => (StatusCode::BAD_GATEWAY, Json(json!({ "error": e }))).into_response(),
    }
}

#[derive(Deserialize, Default)]
pub(super) struct NewSessionBody {
    cwd: Option<String>,
}

pub(super) async fn create_session(
    State(state): State<AppState>,
    body: Option<Json<NewSessionBody>>,
) -> impl IntoResponse {
    let cwd = body.and_then(|b| b.0.cwd);
    match state.engine.new_session(cwd).await {
        Ok(sid) => Json(json!({ "ok": true, "session_id": sid })).into_response(),
        Err(e) => (StatusCode::BAD_REQUEST, Json(json!({ "error": e }))).into_response(),
    }
}

#[derive(Deserialize)]
pub(super) struct LoadSessionBody {
    session_id: String,
    cwd: Option<String>,
}

pub(super) async fn load_session(
    State(state): State<AppState>,
    Json(body): Json<LoadSessionBody>,
) -> impl IntoResponse {
    match state.engine.load_session(&body.session_id, body.cwd).await {
        Ok(()) => Json(json!({ "ok": true })).into_response(),
        Err(e) => (StatusCode::BAD_REQUEST, Json(json!({ "error": e }))).into_response(),
    }
}

pub(super) async fn fork_session(State(state): State<AppState>) -> impl IntoResponse {
    match state.engine.fork_session().await {
        Ok(sid) => Json(json!({ "ok": true, "session_id": sid })).into_response(),
        Err(e) => (StatusCode::BAD_REQUEST, Json(json!({ "error": e }))).into_response(),
    }
}

#[derive(Deserialize)]
pub(super) struct RenameSessionBody {
    session_id: String,
    #[serde(alias = "title")]
    new_title: String,
}

pub(super) async fn rename_session(
    State(state): State<AppState>,
    Json(body): Json<RenameSessionBody>,
) -> impl IntoResponse {
    match state.engine.rename_session(&body.session_id, &body.new_title).await {
        Ok(title) => Json(json!({ "ok": true, "title": title })).into_response(),
        Err(e) => (StatusCode::BAD_REQUEST, Json(json!({ "error": e }))).into_response(),
    }
}

#[derive(Deserialize)]
pub(super) struct DeleteSessionBody {
    session_id: String,
}

pub(super) async fn delete_session(
    State(state): State<AppState>,
    Json(body): Json<DeleteSessionBody>,
) -> impl IntoResponse {
    match state.engine.delete_session(&body.session_id).await {
        Ok(()) => Json(json!({ "ok": true, "deleted": body.session_id })).into_response(),
        Err(e) => (StatusCode::BAD_REQUEST, Json(json!({ "error": e }))).into_response(),
    }
}

#[derive(Deserialize)]
pub(super) struct ConfigOptionBody {
    config_id: String,
    value: String,
}

pub(super) async fn set_config_option(
    State(state): State<AppState>,
    Json(body): Json<ConfigOptionBody>,
) -> impl IntoResponse {
    match state.engine.set_config_option(&body.config_id, &body.value).await {
        Ok(()) => {
            let snap = state.engine.build_snapshot().await;
            Json(json!({ "ok": true, "state": snap })).into_response()
        }
        Err(e) => (StatusCode::BAD_REQUEST, Json(json!({ "error": e }))).into_response(),
    }
}

#[derive(Deserialize)]
pub(super) struct PromptBody {
    text: String,
    #[serde(default)]
    attachments: Vec<AttachmentRef>,
}

pub(super) async fn send_prompt(
    State(state): State<AppState>,
    Json(body): Json<PromptBody>,
) -> impl IntoResponse {
    match state.engine.send_prompt(body.text, body.attachments).await {
        Ok(()) => Json(json!({ "ok": true })).into_response(),
        Err(e) => (StatusCode::BAD_REQUEST, Json(json!({ "error": e }))).into_response(),
    }
}

pub(super) async fn cancel_turn(State(state): State<AppState>) -> impl IntoResponse {
    let _ = state.engine.cancel_turn().await;
    Json(json!({ "ok": true }))
}

#[derive(Deserialize)]
pub(super) struct PermissionBody {
    rpc_id: String,
    option_id: String,
    #[serde(default)]
    auto_approve: bool,
}

pub(super) async fn resolve_permission(
    State(state): State<AppState>,
    Json(body): Json<PermissionBody>,
) -> impl IntoResponse {
    match state
        .engine
        .resolve_permission(&body.rpc_id, &body.option_id, body.auto_approve)
        .await
    {
        Ok(()) => Json(json!({ "ok": true })).into_response(),
        Err(e) => (StatusCode::BAD_REQUEST, Json(json!({ "error": e }))).into_response(),
    }
}
