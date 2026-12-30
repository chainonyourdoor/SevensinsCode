use super::AppState;
use crate::providers::{
    discover_and_test_provider, load_providers, provider_views, save_providers, slugify_id,
    valid_base_url, valid_custom_header, ApiMode, CustomProvider,
};
use axum::extract::{Path as AxumPath, State};
use axum::http::StatusCode;
use axum::response::IntoResponse;
use axum::Json;
use serde::Deserialize;
use serde_json::json;
use std::collections::BTreeMap;

pub(super) async fn get_providers(State(state): State<AppState>) -> impl IntoResponse {
    let store = load_providers(&state.paths);
    Json(json!({
        "active_provider_id": store.active_provider_id,
        "providers": provider_views(&store),
        "fallback_models": store.fallback_models
    }))
}

#[derive(Deserialize)]
pub(super) struct UpsertProviderBody {
    id: Option<String>,
    name: String,
    #[serde(default)]
    api_mode: ApiMode,
    base_url: String,
    #[serde(default)]
    headers: BTreeMap<String, String>,
    #[serde(default)]
    disabled_headers: Vec<String>,
    #[serde(default)]
    api_key: String,
    #[serde(default)]
    extra_api_keys: Option<Vec<String>>,
    #[serde(default)]
    models: Vec<String>,
    #[serde(default)]
    default_model: String,
    #[serde(default = "default_true")]
    enabled: bool,
    #[serde(default)]
    set_active: bool,
}

fn default_true() -> bool {
    true
}

pub(super) async fn upsert_provider(
    State(state): State<AppState>,
    Json(body): Json<UpsertProviderBody>,
) -> impl IntoResponse {
    let name = body.name.trim();
    let base_url = body.base_url.trim().trim_end_matches('/');
    if name.is_empty() || !valid_base_url(base_url) {
        return (
            StatusCode::BAD_REQUEST,
            Json(json!({ "error": "Valid provider name and http(s) base_url are required" })),
        )
            .into_response();
    }

    let mut store = load_providers(&state.paths);
    let id = body
        .id
        .as_deref()
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .map(String::from)
        .unwrap_or_else(|| slugify_id(name));

    let existing = store.providers.iter().find(|p| p.id == id).cloned();
    let api_key = if body.api_key.trim().is_empty() {
        existing.as_ref().map(|p| p.api_key.clone()).unwrap_or_default()
    } else {
        body.api_key.trim().to_string()
    };
    let extra_api_keys = match body.extra_api_keys {
        Some(list) => list.into_iter().map(|s| s.trim().to_string()).filter(|s| !s.is_empty()).collect(),
        None => existing.as_ref().map(|p| p.extra_api_keys.clone()).unwrap_or_default(),
    };
    let headers: BTreeMap<String, String> = body
        .headers
        .into_iter()
        .filter(|(k, v)| valid_custom_header(k, v))
        .collect();
    let models: Vec<String> = body
        .models
        .into_iter()
        .map(|m| m.trim().to_string())
        .filter(|m| !m.is_empty())
        .collect();
    let default_model = if !body.default_model.trim().is_empty() {
        body.default_model.trim().to_string()
    } else {
        models.first().cloned().unwrap_or_default()
    };

    let item = CustomProvider {
        id: id.clone(),
        name: name.to_string(),
        api_mode: body.api_mode,
        base_url: base_url.to_string(),
        headers,
        disabled_headers: body.disabled_headers,
        api_key,
        extra_api_keys,
        models,
        default_model,
        enabled: body.enabled,
    };

    if let Some(slot) = store.providers.iter_mut().find(|p| p.id == id) {
        *slot = item;
    } else {
        store.providers.push(item);
    }
    if body.set_active || store.active_provider_id.is_none() {
        store.active_provider_id = Some(id.clone());
    }

    if let Err(e) = save_providers(&state.paths, &store) {
        return (StatusCode::INTERNAL_SERVER_ERROR, Json(json!({ "error": e }))).into_response();
    }
    state.engine.broadcast_state().await;
    Json(json!({
        "ok": true,
        "id": id,
        "providers": provider_views(&store)
    }))
    .into_response()
}

pub(super) async fn delete_provider(
    State(state): State<AppState>,
    AxumPath(id): AxumPath<String>,
) -> impl IntoResponse {
    let mut store = load_providers(&state.paths);
    store.providers.retain(|p| p.id != id);
    if store.active_provider_id.as_deref() == Some(id.as_str()) {
        store.active_provider_id = store.providers.first().map(|p| p.id.clone());
    }
    if let Err(e) = save_providers(&state.paths, &store) {
        return (StatusCode::INTERNAL_SERVER_ERROR, Json(json!({ "error": e }))).into_response();
    }
    state.engine.broadcast_state().await;
    Json(json!({ "ok": true, "providers": provider_views(&store) })).into_response()
}

pub(super) async fn activate_provider(
    State(state): State<AppState>,
    AxumPath(id): AxumPath<String>,
) -> impl IntoResponse {
    let mut store = load_providers(&state.paths);
    if !store.providers.iter().any(|p| p.id == id) {
        return (StatusCode::NOT_FOUND, Json(json!({ "error": "Provider not found" }))).into_response();
    }
    store.active_provider_id = Some(id);
    if let Err(e) = save_providers(&state.paths, &store) {
        return (StatusCode::INTERNAL_SERVER_ERROR, Json(json!({ "error": e }))).into_response();
    }
    state.engine.broadcast_state().await;
    Json(json!({ "ok": true, "providers": provider_views(&store) })).into_response()
}

pub(super) async fn test_provider_route(
    State(state): State<AppState>,
    AxumPath(id): AxumPath<String>,
) -> impl IntoResponse {
    let store = load_providers(&state.paths);
    let Some(prov) = store.providers.iter().find(|p| p.id == id).cloned() else {
        return (StatusCode::NOT_FOUND, Json(json!({ "error": "Provider not found" }))).into_response();
    };
    Json(discover_and_test_provider(&state.http, &prov).await).into_response()
}

#[derive(Deserialize)]
pub(super) struct DiscoverBody {
    id: Option<String>,
    #[serde(default)]
    api_mode: ApiMode,
    base_url: String,
    #[serde(default)]
    api_key: String,
    #[serde(default)]
    headers: BTreeMap<String, String>,
}

pub(super) async fn discover_provider_models(
    State(state): State<AppState>,
    Json(body): Json<DiscoverBody>,
) -> impl IntoResponse {
    let base_url = body.base_url.trim().trim_end_matches('/');
    if !valid_base_url(base_url) {
        return (
            StatusCode::BAD_REQUEST,
            Json(json!({ "error": "Valid http(s) base_url is required" })),
        )
            .into_response();
    }
    let store = load_providers(&state.paths);
    let fallback_key = body
        .id
        .as_deref()
        .and_then(|id| store.providers.iter().find(|p| p.id == id))
        .map(|p| p.api_key.clone())
        .unwrap_or_default();
    let probe = CustomProvider {
        id: "probe".to_string(),
        name: "probe".to_string(),
        api_mode: body.api_mode,
        base_url: base_url.to_string(),
        headers: body.headers,
        disabled_headers: Vec::new(),
        api_key: if body.api_key.trim().is_empty() {
            fallback_key
        } else {
            body.api_key.trim().to_string()
        },
        extra_api_keys: Vec::new(),
        models: Vec::new(),
        default_model: String::new(),
        enabled: true,
    };
    Json(discover_and_test_provider(&state.http, &probe).await).into_response()
}

#[derive(Deserialize)]
pub(super) struct FallbackModelsBody {
    fallback_models: Vec<String>,
}

pub(super) async fn set_fallback_models(
    State(state): State<AppState>,
    Json(body): Json<FallbackModelsBody>,
) -> impl IntoResponse {
    let mut store = load_providers(&state.paths);
    store.fallback_models = body
        .fallback_models
        .into_iter()
        .map(|s| s.trim().to_string())
        .filter(|s| !s.is_empty())
        .collect();
    if let Err(e) = save_providers(&state.paths, &store) {
        return (StatusCode::INTERNAL_SERVER_ERROR, Json(json!({ "error": e }))).into_response();
    }
    state.engine.broadcast_state().await;
    Json(json!({ "ok": true, "fallback_models": store.fallback_models })).into_response()
}
