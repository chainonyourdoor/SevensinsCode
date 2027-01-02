use super::{AppState, ToolJobState};
use crate::agy::{self, AGY_PROVIDER_ID};
use axum::extract::{Path as AxumPath, Query, State};
use axum::http::{header, StatusCode};
use axum::response::IntoResponse;
use axum::Json;
use serde::Deserialize;
use serde_json::json;
use std::sync::Arc;

#[derive(Deserialize)]
pub(super) struct OverviewQuery {
    #[serde(default)]
    check_updates: Option<String>,
}

pub(super) async fn get_agy_overview(
    State(state): State<AppState>,
    Query(q): Query<OverviewQuery>,
) -> impl IntoResponse {
    let check_updates = matches!(
        q.check_updates.as_deref(),
        Some("1") | Some("true") | Some("yes")
    );
    Json(agy::build_overview(&state.paths, &state.http, check_updates, &state.tool_jobs).await)
        .into_response()
}

#[derive(Deserialize)]
pub(super) struct BinaryActionBody {
    action: String, // "install" | "update" | "uninstall"
}

pub(super) async fn run_agy_binary_action(
    State(state): State<AppState>,
    Json(body): Json<BinaryActionBody>,
) -> impl IntoResponse {
    let action = body.action.trim().to_ascii_lowercase();
    if !matches!(action.as_str(), "install" | "update" | "uninstall") {
        return (
            StatusCode::BAD_REQUEST,
            Json(json!({ "error": "action must be install, update, or uninstall" })),
        )
            .into_response();
    }

    {
        let mut jobs = state.tool_jobs.lock().unwrap();
        if let Some(existing) = jobs.get(AGY_PROVIDER_ID) {
            if existing.status == "running" {
                return Json(json!({ "ok": true, "already_running": true, "job": existing }))
                    .into_response();
            }
        }
        jobs.insert(
            AGY_PROVIDER_ID.to_string(),
            ToolJobState {
                tool_id: AGY_PROVIDER_ID.to_string(),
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
    let engine = state.engine.clone();
    let action_bg = action.clone();

    tokio::spawn(async move {
        let res: Result<(), String> = if action_bg == "uninstall" {
            agy::uninstall_binary(&paths, &jobs).await
        } else {
            agy::install_or_update_binary(&paths, &http, &jobs, &action_bg)
                .await
                .map(|_| ())
        };
        engine.agy_acp.reset().await;
        crate::engine::llm::agy_ccpa::invalidate_cache();
        if let Err(err) = res {
            if let Ok(mut map) = jobs.lock() {
                if let Some(j) = map.get_mut(AGY_PROVIDER_ID) {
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

#[derive(Deserialize)]
pub(super) struct SwitchBody {
    profile_id: String,
}

pub(super) async fn switch_agy_account(
    State(state): State<AppState>,
    Json(body): Json<SwitchBody>,
) -> impl IntoResponse {
    match agy::switch_agy_account(&state.paths, &body.profile_id) {
        Ok(()) => {
            state.engine.agy_acp.reset().await;
            crate::engine::llm::agy_ccpa::invalidate_cache();
            let _ = agy::fetch_and_cache_agy_models(&state.paths).await;
            state.engine.broadcast_state().await;
            Json(json!({
                "ok": true,
                "overview": agy::build_overview(&state.paths, &state.http, false, &state.tool_jobs).await
            }))
            .into_response()
        }
        Err(e) => (StatusCode::BAD_REQUEST, Json(json!({ "error": e }))).into_response(),
    }
}

pub(super) async fn logout_agy_account(
    State(state): State<AppState>,
    AxumPath(id): AxumPath<String>,
) -> impl IntoResponse {
    agy::logout_agy_account(&state.paths, &id);
    state.engine.agy_acp.reset().await;
    crate::engine::llm::agy_ccpa::invalidate_cache();
    state.engine.broadcast_state().await;
    Json(json!({
        "ok": true,
        "overview": agy::build_overview(&state.paths, &state.http, false, &state.tool_jobs).await
    }))
    .into_response()
}

#[derive(Deserialize)]
pub(super) struct UsageQuery {
    profile_id: Option<String>,
}

pub(super) async fn get_agy_usage(
    State(state): State<AppState>,
    Query(q): Query<UsageQuery>,
) -> impl IntoResponse {
    Json(agy::fetch_agy_usage(&state.paths, q.profile_id.as_deref()).await).into_response()
}

pub(super) async fn refresh_agy_models(State(state): State<AppState>) -> impl IntoResponse {
    let models = agy::fetch_and_cache_agy_models(&state.paths).await;
    state.engine.broadcast_state().await;
    Json(json!({ "ok": true, "models": models })).into_response()
}

pub(super) async fn export_agy_vault(State(state): State<AppState>) -> impl IntoResponse {
    agy::refresh_missing_emails(&state.paths).await;
    match agy::export_agy_vault_zip(&state.paths) {
        Ok((bytes, count)) => (
            StatusCode::OK,
            [
                (header::CONTENT_TYPE, "application/zip".to_string()),
                (
                    header::CONTENT_DISPOSITION,
                    "attachment; filename=\"sevensins-agy-accounts.zip\"".to_string(),
                ),
                (
                    header::HeaderName::from_static("x-exported-count"),
                    count.to_string(),
                ),
            ],
            bytes,
        )
            .into_response(),
        Err(e) => (StatusCode::BAD_REQUEST, Json(json!({ "error": e }))).into_response(),
    }
}

pub(super) async fn import_agy_vault(
    State(state): State<AppState>,
    body: axum::body::Bytes,
) -> impl IntoResponse {
    if body.is_empty() {
        return (
            StatusCode::BAD_REQUEST,
            Json(json!({ "error": "Empty backup file" })),
        )
            .into_response();
    }
    match agy::import_agy_vault_zip(&state.paths, &body) {
        Ok(count) => {
            state.engine.agy_acp.reset().await;
            crate::engine::llm::agy_ccpa::invalidate_cache();
            agy::refresh_missing_emails(&state.paths).await;
            let _ = agy::fetch_and_cache_agy_models(&state.paths).await;
            state.engine.broadcast_state().await;
            Json(json!({
                "ok": true,
                "imported_count": count,
                "overview": agy::build_overview(&state.paths, &state.http, false, &state.tool_jobs).await
            }))
            .into_response()
        }
        Err(e) => (StatusCode::BAD_REQUEST, Json(json!({ "error": e }))).into_response(),
    }
}

pub(super) async fn get_agy_oauth_state(State(state): State<AppState>) -> impl IntoResponse {
    Json(state.agy_oauth.state().await).into_response()
}

pub(super) async fn start_agy_oauth(State(state): State<AppState>) -> impl IntoResponse {
    let engine = Arc::clone(&state.engine);
    let on_done: Arc<dyn Fn() + Send + Sync> = Arc::new(move || {
        crate::engine::llm::agy_ccpa::invalidate_cache();
        let eng = Arc::clone(&engine);
        tokio::spawn(async move {
            eng.broadcast_state().await;
        });
    });
    match state.agy_oauth.start_oauth(state.paths.clone(), on_done).await {
        Ok(st) => Json(st).into_response(),
        Err(e) => (StatusCode::BAD_REQUEST, Json(json!({ "error": e }))).into_response(),
    }
}

#[derive(Deserialize)]
pub(super) struct SubmitCodeBody {
    code: String,
}

pub(super) async fn submit_agy_oauth(
    State(state): State<AppState>,
    Json(body): Json<SubmitCodeBody>,
) -> impl IntoResponse {
    match state.agy_oauth.submit_code(&body.code).await {
        Ok(()) => Json(json!({ "ok": true })).into_response(),
        Err(e) => (StatusCode::BAD_REQUEST, Json(json!({ "error": e }))).into_response(),
    }
}

pub(super) async fn cancel_agy_oauth(State(state): State<AppState>) -> impl IntoResponse {
    state.agy_oauth.cancel().await;
    Json(json!({ "ok": true })).into_response()
}
