use super::{AppState, ToolJobState};
use crate::infinite::{self, INFINITE_PROVIDER_ID};
use axum::extract::{Query, State};
use axum::http::StatusCode;
use axum::response::IntoResponse;
use axum::Json;
use reqwest::Method;
use serde::Deserialize;
use serde_json::{json, Value};

#[derive(Deserialize)]
pub(super) struct OverviewQuery {
    #[serde(default)]
    check_updates: Option<String>,
}

pub(super) async fn get_infinite_overview(
    State(state): State<AppState>,
    Query(q): Query<OverviewQuery>,
) -> impl IntoResponse {
    let check_updates = matches!(
        q.check_updates.as_deref(),
        Some("1") | Some("true") | Some("yes")
    );
    let overview =
        infinite::build_overview(&state.paths, &state.http, check_updates, &state.tool_jobs).await;
    Json(overview).into_response()
}

#[derive(Deserialize)]
pub(super) struct InfiniteActionBody {
    action: String, // "install" | "update" | "uninstall"
}

pub(super) async fn run_infinite_action(
    State(state): State<AppState>,
    Json(body): Json<InfiniteActionBody>,
) -> impl IntoResponse {
    let action = body.action.trim().to_ascii_lowercase();
    if !matches!(action.as_str(), "install" | "update" | "repair" | "uninstall") {
        return (
            StatusCode::BAD_REQUEST,
            Json(json!({ "error": "action must be install, update, repair, or uninstall" })),
        )
            .into_response();
    }

    {
        let mut jobs = state.tool_jobs.lock().unwrap();
        if let Some(existing) = jobs.get(INFINITE_PROVIDER_ID) {
            if existing.status == "running" {
                return Json(json!({ "ok": true, "already_running": true, "job": existing })).into_response();
            }
        }
        jobs.insert(
            INFINITE_PROVIDER_ID.to_string(),
            ToolJobState {
                tool_id: INFINITE_PROVIDER_ID.to_string(),
                action: action.clone(),
                status: "running".to_string(),
                phase: "Starting...".to_string(),
                progress: 0.03,
                log: String::new(),
                error: None,
            },
        );
    }

    let paths = state.paths.clone();
    let http = state.http.clone();
    let jobs = state.tool_jobs.clone();
    let pkg_lock = state.pkg_lock.clone();
    let engine = state.engine.clone();
    let action_bg = action.clone();

    tokio::spawn(async move {
        let res: Result<(), String> = if action_bg == "uninstall" {
            infinite::uninstall(&paths, &http, &jobs).await
        } else {
            infinite::install_or_update(&paths, &http, &jobs, &pkg_lock, &action_bg)
                .await
                .map(|_| ())
        };
        engine.infinite_acp.reset().await;
        if let Err(err) = res {
            if let Ok(mut map) = jobs.lock() {
                if let Some(j) = map.get_mut(INFINITE_PROVIDER_ID) {
                    j.status = "error".to_string();
                    j.phase = "Failed".to_string();
                    j.error = Some(err.clone());
                    if !j.log.is_empty() {
                        j.log.push('\n');
                    }
                    j.log.push_str(&err);
                }
            }
        }
        engine.broadcast_state().await;
    });

    Json(json!({ "ok": true, "action": action })).into_response()
}

pub(super) async fn start_infinite_sidecar(State(state): State<AppState>) -> impl IntoResponse {
    match infinite::ensure_auto_ready(&state.paths, &state.http).await {
        Ok(_) => {
            let overview =
                infinite::build_overview(&state.paths, &state.http, false, &state.tool_jobs).await;
            state.engine.broadcast_state().await;
            Json(json!({ "ok": true, "overview": overview })).into_response()
        }
        Err(e) => (StatusCode::BAD_REQUEST, Json(json!({ "error": e }))).into_response(),
    }
}

pub(super) async fn stop_infinite_sidecar(State(state): State<AppState>) -> impl IntoResponse {
    state.engine.infinite_acp.reset().await;
    match infinite::stop_sidecar(&state.paths, &state.http).await {
        Ok(_) => {
            let overview =
                infinite::build_overview(&state.paths, &state.http, false, &state.tool_jobs).await;
            state.engine.broadcast_state().await;
            Json(json!({ "ok": true, "overview": overview })).into_response()
        }
        Err(e) => (StatusCode::BAD_REQUEST, Json(json!({ "error": e }))).into_response(),
    }
}

pub(super) async fn refresh_infinite_models(State(state): State<AppState>) -> impl IntoResponse {
    let models = infinite::fetch_and_cache_free_models(&state.paths, &state.http).await;
    state.engine.broadcast_state().await;
    Json(json!({ "ok": true, "models": models })).into_response()
}

async fn proxy_infinite_action(
    state: &AppState,
    method: Method,
    path_and_query: &str,
    body: Option<Value>,
    timeout_secs: u64,
    auto_start: bool,
) -> axum::response::Response {
    if auto_start {
        if let Err(e) = infinite::ensure_sidecar_running(&state.paths, &state.http).await {
            return (StatusCode::BAD_REQUEST, Json(json!({ "error": e }))).into_response();
        }
    }
    match infinite::sidecar_request(&state.paths, &state.http, method, path_and_query, body, timeout_secs).await {
        Ok(res) => Json(res).into_response(),
        Err(e) => (StatusCode::BAD_GATEWAY, Json(json!({ "error": e }))).into_response(),
    }
}

#[derive(Deserialize)]
pub(super) struct InfiniteModeBody {
    mode: String,
}

pub(super) async fn set_infinite_mode(
    State(state): State<AppState>,
    Json(body): Json<InfiniteModeBody>,
) -> impl IntoResponse {
    let mode = body.mode.trim().to_ascii_uppercase();
    if mode.is_empty() || !mode.bytes().all(|b| b.is_ascii_alphanumeric() || b == b'_' || b == b'-') {
        return (
            StatusCode::BAD_REQUEST,
            Json(json!({ "error": "Invalid Infinite mode" })),
        )
            .into_response();
    }
    let path = format!("/mode?mode={mode}");
    proxy_infinite_action(&state, Method::POST, &path, None, 120, true).await
}

pub(super) async fn infinite_new_ip(State(state): State<AppState>) -> impl IntoResponse {
    proxy_infinite_action(&state, Method::POST, "/new-ip", None, 120, true).await
}

pub(super) async fn infinite_check_ip(State(state): State<AppState>) -> impl IntoResponse {
    proxy_infinite_action(&state, Method::POST, "/check-ip", None, 45, true).await
}

pub(super) async fn infinite_clear_burned(State(state): State<AppState>) -> impl IntoResponse {
    proxy_infinite_action(&state, Method::POST, "/clear-burned", None, 15, true).await
}

pub(super) async fn infinite_cancel(State(state): State<AppState>) -> impl IntoResponse {
    proxy_infinite_action(&state, Method::POST, "/cancel", None, 15, false).await
}

pub(super) async fn infinite_auto_connect(State(state): State<AppState>) -> impl IntoResponse {
    proxy_infinite_action(&state, Method::POST, "/auto-connect", None, 120, true).await
}

pub(super) async fn save_infinite_options(
    State(state): State<AppState>,
    Json(body): Json<Value>,
) -> impl IntoResponse {
    proxy_infinite_action(&state, Method::POST, "/options", Some(body), 20, true).await
}

pub(super) async fn reset_infinite_defaults(State(state): State<AppState>) -> impl IntoResponse {
    proxy_infinite_action(&state, Method::POST, "/defaults", None, 20, true).await
}

pub(super) async fn infinite_fetch_proxy_list(
    State(state): State<AppState>,
    Json(body): Json<Value>,
) -> impl IntoResponse {
    proxy_infinite_action(&state, Method::POST, "/proxy/fetch-list", Some(body), 30, true).await
}

pub(super) async fn get_infinite_diagnostics(State(state): State<AppState>) -> impl IntoResponse {
    proxy_infinite_action(&state, Method::GET, "/diagnostics", None, 10, false).await
}
