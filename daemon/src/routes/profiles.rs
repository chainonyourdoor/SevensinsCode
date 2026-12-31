use super::AppState;
use crate::profiles::{
    activate_profile, add_profile_memory, approve_pending_skill, build_profiles_overview,
    create_profile, delete_profile, delete_profile_memory, delete_profile_skill,
    dismiss_pending_skill, load_profile_detail, save_profile_file, toggle_profile_skill,
    update_profile_memory, update_profile_meta, upsert_profile_skill,
};
use axum::extract::{Path as AxumPath, State};
use axum::http::StatusCode;
use axum::response::IntoResponse;
use axum::Json;
use serde::Deserialize;
use serde_json::json;

pub(super) async fn get_profiles_overview(State(state): State<AppState>) -> impl IntoResponse {
    let ov = build_profiles_overview(&state.paths);
    Json(json!({ "ok": true, "overview": ov }))
}

pub(super) async fn get_profile_detail(
    State(state): State<AppState>,
    AxumPath(id): AxumPath<String>,
) -> impl IntoResponse {
    match load_profile_detail(&state.paths, &id) {
        Ok(detail) => Json(json!({ "ok": true, "profile": detail })).into_response(),
        Err(e) => (StatusCode::NOT_FOUND, Json(json!({ "error": e }))).into_response(),
    }
}

#[derive(Deserialize)]
pub(super) struct CreateProfileBody {
    name: String,
    #[serde(default)]
    description: String,
    #[serde(default = "default_true_bool")]
    auto_learn_skills: bool,
    soul: Option<String>,
    agents: Option<String>,
}

fn default_true_bool() -> bool {
    true
}

pub(super) async fn create_profile_route(
    State(state): State<AppState>,
    Json(body): Json<CreateProfileBody>,
) -> impl IntoResponse {
    match create_profile(
        &state.paths,
        &body.name,
        &body.description,
        body.auto_learn_skills,
        body.soul.as_deref(),
        body.agents.as_deref(),
    ) {
        Ok(detail) => {
            state.engine.broadcast_state().await;
            Json(json!({
                "ok": true,
                "profile": detail,
                "overview": build_profiles_overview(&state.paths)
            }))
            .into_response()
        }
        Err(e) => (StatusCode::BAD_REQUEST, Json(json!({ "error": e }))).into_response(),
    }
}

#[derive(Deserialize)]
pub(super) struct UpdateProfileBody {
    name: Option<String>,
    description: Option<String>,
    auto_learn_skills: Option<bool>,
}

pub(super) async fn update_profile_route(
    State(state): State<AppState>,
    AxumPath(id): AxumPath<String>,
    Json(body): Json<UpdateProfileBody>,
) -> impl IntoResponse {
    match update_profile_meta(
        &state.paths,
        &id,
        body.name.as_deref(),
        body.description.as_deref(),
        body.auto_learn_skills,
    ) {
        Ok(detail) => {
            state.engine.broadcast_state().await;
            Json(json!({
                "ok": true,
                "profile": detail,
                "overview": build_profiles_overview(&state.paths)
            }))
            .into_response()
        }
        Err(e) => (StatusCode::BAD_REQUEST, Json(json!({ "error": e }))).into_response(),
    }
}

pub(super) async fn activate_profile_route(
    State(state): State<AppState>,
    AxumPath(id): AxumPath<String>,
) -> impl IntoResponse {
    match activate_profile(&state.paths, &id) {
        Ok(ov) => {
            state.engine.broadcast_state().await;
            Json(json!({ "ok": true, "overview": ov })).into_response()
        }
        Err(e) => (StatusCode::BAD_REQUEST, Json(json!({ "error": e }))).into_response(),
    }
}

pub(super) async fn delete_profile_route(
    State(state): State<AppState>,
    AxumPath(id): AxumPath<String>,
) -> impl IntoResponse {
    match delete_profile(&state.paths, &id) {
        Ok(ov) => {
            state.engine.broadcast_state().await;
            Json(json!({ "ok": true, "overview": ov })).into_response()
        }
        Err(e) => (StatusCode::BAD_REQUEST, Json(json!({ "error": e }))).into_response(),
    }
}

#[derive(Deserialize)]
pub(super) struct SaveProfileFileBody {
    target: String,
    content: String,
}

pub(super) async fn save_profile_file_route(
    State(state): State<AppState>,
    AxumPath(id): AxumPath<String>,
    Json(body): Json<SaveProfileFileBody>,
) -> impl IntoResponse {
    match save_profile_file(&state.paths, &id, &body.target, &body.content) {
        Ok(detail) => Json(json!({
            "ok": true,
            "profile": detail,
            "overview": build_profiles_overview(&state.paths)
        }))
        .into_response(),
        Err(e) => (StatusCode::BAD_REQUEST, Json(json!({ "error": e }))).into_response(),
    }
}

#[derive(Deserialize)]
pub(super) struct AddProfileMemoryBody {
    content: String,
}

pub(super) async fn add_profile_memory_route(
    State(state): State<AppState>,
    AxumPath(id): AxumPath<String>,
    Json(body): Json<AddProfileMemoryBody>,
) -> impl IntoResponse {
    match add_profile_memory(&state.paths, &id, &body.content) {
        Ok(detail) => Json(json!({
            "ok": true,
            "profile": detail,
            "overview": build_profiles_overview(&state.paths)
        }))
        .into_response(),
        Err(e) => (StatusCode::BAD_REQUEST, Json(json!({ "error": e }))).into_response(),
    }
}

#[derive(Deserialize)]
pub(super) struct UpdateProfileMemoryBody {
    content: Option<String>,
    enabled: Option<bool>,
}

pub(super) async fn update_profile_memory_route(
    State(state): State<AppState>,
    AxumPath((id, mem_id)): AxumPath<(String, String)>,
    Json(body): Json<UpdateProfileMemoryBody>,
) -> impl IntoResponse {
    match update_profile_memory(
        &state.paths,
        &id,
        &mem_id,
        body.content.as_deref(),
        body.enabled,
    ) {
        Ok(detail) => Json(json!({
            "ok": true,
            "profile": detail,
            "overview": build_profiles_overview(&state.paths)
        }))
        .into_response(),
        Err(e) => (StatusCode::BAD_REQUEST, Json(json!({ "error": e }))).into_response(),
    }
}

pub(super) async fn delete_profile_memory_route(
    State(state): State<AppState>,
    AxumPath((id, mem_id)): AxumPath<(String, String)>,
) -> impl IntoResponse {
    match delete_profile_memory(&state.paths, &id, &mem_id) {
        Ok(detail) => Json(json!({
            "ok": true,
            "profile": detail,
            "overview": build_profiles_overview(&state.paths)
        }))
        .into_response(),
        Err(e) => (StatusCode::BAD_REQUEST, Json(json!({ "error": e }))).into_response(),
    }
}

#[derive(Deserialize)]
pub(super) struct UpsertProfileSkillBody {
    slug: Option<String>,
    name: String,
    #[serde(default)]
    description: String,
    content: String,
    enabled: Option<bool>,
}

pub(super) async fn upsert_profile_skill_route(
    State(state): State<AppState>,
    AxumPath(id): AxumPath<String>,
    Json(body): Json<UpsertProfileSkillBody>,
) -> impl IntoResponse {
    match upsert_profile_skill(
        &state.paths,
        &id,
        body.slug.as_deref(),
        &body.name,
        &body.description,
        &body.content,
        body.enabled,
        "manual",
    ) {
        Ok(detail) => Json(json!({
            "ok": true,
            "profile": detail,
            "overview": build_profiles_overview(&state.paths)
        }))
        .into_response(),
        Err(e) => (StatusCode::BAD_REQUEST, Json(json!({ "error": e }))).into_response(),
    }
}

#[derive(Deserialize)]
pub(super) struct ToggleProfileSkillBody {
    enabled: bool,
}

pub(super) async fn toggle_profile_skill_route(
    State(state): State<AppState>,
    AxumPath((id, slug)): AxumPath<(String, String)>,
    Json(body): Json<ToggleProfileSkillBody>,
) -> impl IntoResponse {
    match toggle_profile_skill(&state.paths, &id, &slug, body.enabled) {
        Ok(detail) => Json(json!({
            "ok": true,
            "profile": detail,
            "overview": build_profiles_overview(&state.paths)
        }))
        .into_response(),
        Err(e) => (StatusCode::BAD_REQUEST, Json(json!({ "error": e }))).into_response(),
    }
}

pub(super) async fn delete_profile_skill_route(
    State(state): State<AppState>,
    AxumPath((id, slug)): AxumPath<(String, String)>,
) -> impl IntoResponse {
    match delete_profile_skill(&state.paths, &id, &slug) {
        Ok(detail) => Json(json!({
            "ok": true,
            "profile": detail,
            "overview": build_profiles_overview(&state.paths)
        }))
        .into_response(),
        Err(e) => (StatusCode::BAD_REQUEST, Json(json!({ "error": e }))).into_response(),
    }
}

pub(super) async fn approve_pending_skill_route(
    State(state): State<AppState>,
    AxumPath(proposal_id): AxumPath<String>,
) -> impl IntoResponse {
    match approve_pending_skill(&state.paths, &proposal_id) {
        Ok(ov) => {
            state.engine.broadcast_state().await;
            Json(json!({ "ok": true, "overview": ov })).into_response()
        }
        Err(e) => (StatusCode::BAD_REQUEST, Json(json!({ "error": e }))).into_response(),
    }
}

pub(super) async fn dismiss_pending_skill_route(
    State(state): State<AppState>,
    AxumPath(proposal_id): AxumPath<String>,
) -> impl IntoResponse {
    match dismiss_pending_skill(&state.paths, &proposal_id) {
        Ok(ov) => {
            state.engine.broadcast_state().await;
            Json(json!({ "ok": true, "overview": ov })).into_response()
        }
        Err(e) => (StatusCode::BAD_REQUEST, Json(json!({ "error": e }))).into_response(),
    }
}
