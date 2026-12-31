use super::AppState;
use crate::agy;
use axum::extract::{Path as AxumPath, Query, State};
use axum::http::{header, StatusCode};
use axum::response::IntoResponse;
use axum::Json;
use serde::Deserialize;
use serde_json::json;
use std::sync::Arc;

pub(super) async fn get_agy_overview(State(state): State<AppState>) -> impl IntoResponse {
    Json(agy::build_overview(&state.paths).await).into_response()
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
            let _ = agy::fetch_and_cache_agy_models(&state.paths).await;
            state.engine.broadcast_state().await;
            Json(json!({
                "ok": true,
                "overview": agy::build_overview(&state.paths).await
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
    state.engine.broadcast_state().await;
    Json(json!({
        "ok": true,
        "overview": agy::build_overview(&state.paths).await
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
            agy::refresh_missing_emails(&state.paths).await;
            let _ = agy::fetch_and_cache_agy_models(&state.paths).await;
            state.engine.broadcast_state().await;
            Json(json!({
                "ok": true,
                "imported_count": count,
                "overview": agy::build_overview(&state.paths).await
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
