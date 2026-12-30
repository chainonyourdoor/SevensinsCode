use super::AppState;
use axum::extract::State;
use axum::http::StatusCode;
use axum::response::IntoResponse;
use axum::Json;
use serde::Deserialize;
use serde_json::json;

#[derive(Deserialize, Default)]
pub(super) struct StartTerminalBody {
    cwd: Option<String>,
    cols: Option<u16>,
    rows: Option<u16>,
}

pub(super) async fn start_terminal(
    State(state): State<AppState>,
    body: Option<Json<StartTerminalBody>>,
) -> impl IntoResponse {
    let b = body.map(|j| j.0).unwrap_or_default();
    let cols = b.cols.unwrap_or(80);
    let rows = b.rows.unwrap_or(28);
    match state.pty.start(b.cwd.as_deref(), cols, rows) {
        Ok(snap) => Json(snap).into_response(),
        Err(e) => (StatusCode::INTERNAL_SERVER_ERROR, Json(json!({ "error": e }))).into_response(),
    }
}

pub(super) async fn get_terminal_state(State(state): State<AppState>) -> impl IntoResponse {
    match state.pty.state() {
        Some(snap) => Json(snap).into_response(),
        None => Json(json!({
            "session_id": "",
            "running": false,
            "exit_code": null,
            "cwd": "",
            "cols": 80,
            "rows": 28,
            "output": ""
        }))
        .into_response(),
    }
}

#[derive(Deserialize)]
pub(super) struct TerminalInputBody {
    data: String,
}

pub(super) async fn send_terminal_input(
    State(state): State<AppState>,
    Json(body): Json<TerminalInputBody>,
) -> impl IntoResponse {
    match state.pty.send_input(&body.data) {
        Ok(snap) => Json(snap).into_response(),
        Err(e) => (StatusCode::BAD_REQUEST, Json(json!({ "error": e }))).into_response(),
    }
}

#[derive(Deserialize)]
pub(super) struct TerminalResizeBody {
    cols: u16,
    rows: u16,
}

pub(super) async fn resize_terminal(
    State(state): State<AppState>,
    Json(body): Json<TerminalResizeBody>,
) -> impl IntoResponse {
    match state.pty.resize(body.cols, body.rows) {
        Ok(()) => Json(json!({ "ok": true })).into_response(),
        Err(e) => (StatusCode::BAD_REQUEST, Json(json!({ "error": e }))).into_response(),
    }
}

pub(super) async fn stop_terminal(State(state): State<AppState>) -> impl IntoResponse {
    state.pty.stop();
    Json(json!({ "ok": true }))
}
