use super::AppState;
use crate::config::atomic_write;
use crate::ecosystem::{build_ecosystem_overview, delete_mcp_server, upsert_mcp_server, UpsertMcpRequest};
use crate::workspace::{
    classify_extension, clear_uploads as clear_uploads_disk, create_directory, create_file,
    delete_fs_entry, get_git_diff, get_git_status, list_directory, load_memories,
    read_file_preview, rename_fs_entry, safe_upload_name, save_and_sync_memories,
    search_workspace_files, uploads_total_bytes, write_text_file, MemoryState,
};
use axum::extract::{Multipart, Path as AxumPath, Query, State};
use axum::http::{header, StatusCode};
use axum::response::IntoResponse;
use axum::Json;
use serde::Deserialize;
use serde_json::json;
use std::path::PathBuf;

#[derive(Deserialize)]
pub(super) struct DirQuery {
    path: Option<String>,
    #[serde(default)]
    show_hidden: bool,
}

pub(super) async fn get_dirs(
    State(state): State<AppState>,
    Query(q): Query<DirQuery>,
) -> impl IntoResponse {
    Json(list_directory(&state.paths, q.path.as_deref(), q.show_hidden))
}

#[derive(Deserialize)]
pub(super) struct PreviewQuery {
    path: String,
}

pub(super) async fn get_file_preview(Query(q): Query<PreviewQuery>) -> impl IntoResponse {
    Json(read_file_preview(&q.path))
}

#[derive(Deserialize)]
pub(super) struct MkdirBody {
    parent: String,
    name: String,
}

pub(super) async fn mkdir_route(Json(body): Json<MkdirBody>) -> impl IntoResponse {
    match create_directory(&body.parent, &body.name) {
        Ok(path) => Json(json!({ "ok": true, "path": path })).into_response(),
        Err(e) => (StatusCode::BAD_REQUEST, Json(json!({ "error": e }))).into_response(),
    }
}

#[derive(Deserialize)]
pub(super) struct CreateFileBody {
    parent: String,
    name: String,
    #[serde(default)]
    content: String,
}

pub(super) async fn create_file_route(Json(body): Json<CreateFileBody>) -> impl IntoResponse {
    match create_file(&body.parent, &body.name, &body.content) {
        Ok(path) => Json(json!({ "ok": true, "path": path })).into_response(),
        Err(e) => (StatusCode::BAD_REQUEST, Json(json!({ "error": e }))).into_response(),
    }
}

#[derive(Deserialize)]
pub(super) struct SaveFileBody {
    path: String,
    content: String,
}

pub(super) async fn save_file_route(Json(body): Json<SaveFileBody>) -> impl IntoResponse {
    match write_text_file(&body.path, &body.content) {
        Ok(()) => Json(json!({ "ok": true })).into_response(),
        Err(e) => (StatusCode::BAD_REQUEST, Json(json!({ "error": e }))).into_response(),
    }
}

#[derive(Deserialize)]
pub(super) struct RenameFsBody {
    path: String,
    new_name: String,
}

pub(super) async fn rename_fs_route(Json(body): Json<RenameFsBody>) -> impl IntoResponse {
    match rename_fs_entry(&body.path, &body.new_name) {
        Ok(new_path) => Json(json!({ "ok": true, "path": new_path })).into_response(),
        Err(e) => (StatusCode::BAD_REQUEST, Json(json!({ "error": e }))).into_response(),
    }
}

#[derive(Deserialize)]
pub(super) struct DeleteFsBody {
    path: String,
}

pub(super) async fn delete_fs_route(Json(body): Json<DeleteFsBody>) -> impl IntoResponse {
    match delete_fs_entry(&body.path) {
        Ok(()) => Json(json!({ "ok": true })).into_response(),
        Err(e) => (StatusCode::BAD_REQUEST, Json(json!({ "error": e }))).into_response(),
    }
}

#[derive(Deserialize)]
pub(super) struct SearchQuery {
    root: Option<String>,
    q: String,
    limit: Option<usize>,
}

pub(super) async fn search_workspace_files_route(
    State(state): State<AppState>,
    Query(q): Query<SearchQuery>,
) -> impl IntoResponse {
    let items = search_workspace_files(&state.paths, q.root.as_deref(), &q.q, q.limit.unwrap_or(15));
    Json(json!({ "ok": true, "files": items }))
}

#[derive(Deserialize)]
pub(super) struct GitQuery {
    root: Option<String>,
    path: Option<String>,
}

pub(super) async fn git_status_route(
    State(state): State<AppState>,
    Query(q): Query<GitQuery>,
) -> impl IntoResponse {
    Json(get_git_status(&state.paths, q.root.as_deref()))
}

pub(super) async fn git_diff_route(
    State(state): State<AppState>,
    Query(q): Query<GitQuery>,
) -> impl IntoResponse {
    match get_git_diff(&state.paths, q.root.as_deref(), q.path.as_deref().unwrap_or("")) {
        Ok(d) => Json(d).into_response(),
        Err(e) => (StatusCode::BAD_REQUEST, Json(json!({ "error": e }))).into_response(),
    }
}

pub(super) async fn get_ecosystem_overview(State(state): State<AppState>) -> impl IntoResponse {
    let snap = state.engine.build_snapshot().await;
    let cwd = if snap.cwd.is_empty() { None } else { Some(PathBuf::from(&snap.cwd)) };
    Json(build_ecosystem_overview(&state.paths, cwd.as_deref()))
}

pub(super) async fn upsert_mcp_route(
    State(state): State<AppState>,
    Json(body): Json<UpsertMcpRequest>,
) -> impl IntoResponse {
    if let Err(e) = upsert_mcp_server(&state.paths, body) {
        return (StatusCode::BAD_REQUEST, Json(json!({ "error": e }))).into_response();
    }
    let snap = state.engine.build_snapshot().await;
    let cwd = if snap.cwd.is_empty() { None } else { Some(PathBuf::from(&snap.cwd)) };
    state.engine.mcp.reload(cwd.as_deref()).await;
    Json(build_ecosystem_overview(&state.paths, cwd.as_deref())).into_response()
}

#[derive(Deserialize)]
pub(super) struct DeleteMcpQuery {
    name: String,
}

pub(super) async fn delete_mcp_route(
    State(state): State<AppState>,
    Query(q): Query<DeleteMcpQuery>,
) -> impl IntoResponse {
    if let Err(e) = delete_mcp_server(&state.paths, &q.name) {
        return (StatusCode::BAD_REQUEST, Json(json!({ "error": e }))).into_response();
    }
    let snap = state.engine.build_snapshot().await;
    let cwd = if snap.cwd.is_empty() { None } else { Some(PathBuf::from(&snap.cwd)) };
    state.engine.mcp.reload(cwd.as_deref()).await;
    Json(build_ecosystem_overview(&state.paths, cwd.as_deref())).into_response()
}

pub(super) async fn get_memories(State(state): State<AppState>) -> impl IntoResponse {
    Json(load_memories(&state.paths))
}

pub(super) async fn put_memories(
    State(state): State<AppState>,
    Json(body): Json<MemoryState>,
) -> impl IntoResponse {
    match save_and_sync_memories(&state.paths, &body) {
        Ok(()) => Json(json!({ "ok": true })).into_response(),
        Err(e) => (StatusCode::INTERNAL_SERVER_ERROR, Json(json!({ "error": e.to_string() }))).into_response(),
    }
}

pub(super) async fn list_uploads(State(state): State<AppState>) -> impl IntoResponse {
    Json(json!({ "bytes": uploads_total_bytes(&state.paths) }))
}

pub(super) async fn upload_file(
    State(state): State<AppState>,
    mut multipart: Multipart,
) -> impl IntoResponse {
    while let Ok(Some(field)) = multipart.next_field().await {
        let filename = field.file_name().unwrap_or("upload.bin").to_string();
        let Ok(bytes) = field.bytes().await else {
            return (StatusCode::BAD_REQUEST, Json(json!({ "error": "Failed reading upload" }))).into_response();
        };
        let saved_name = safe_upload_name(&filename);
        let dest = state.paths.uploads_dir().join(&saved_name);
        if let Err(e) = atomic_write(&dest, &bytes, 0o600) {
            return (StatusCode::INTERNAL_SERVER_ERROR, Json(json!({ "error": e.to_string() }))).into_response();
        }
        let (kind, mime) = classify_extension(&filename);
        return Json(json!({
            "id": format!("att-{}", &uuid::Uuid::new_v4().to_string()[..10]),
            "name": filename,
            "saved_name": saved_name,
            "path": dest.to_string_lossy(),
            "mime_type": mime,
            "size": bytes.len(),
            "kind": kind,
            "preview_url": format!("/api/uploads/{saved_name}")
        }))
        .into_response();
    }
    (StatusCode::BAD_REQUEST, Json(json!({ "error": "No file field in multipart upload" }))).into_response()
}

pub(super) async fn get_upload_file(
    State(state): State<AppState>,
    AxumPath(name): AxumPath<String>,
) -> impl IntoResponse {
    if name.contains('/') || name.contains("..") {
        return (StatusCode::BAD_REQUEST, "Invalid name").into_response();
    }
    let path = state.paths.uploads_dir().join(&name);
    match std::fs::read(&path) {
        Ok(bytes) => ([(header::CONTENT_TYPE, "application/octet-stream")], bytes).into_response(),
        Err(_) => (StatusCode::NOT_FOUND, "Not found").into_response(),
    }
}

pub(super) async fn clear_uploads(State(state): State<AppState>) -> impl IntoResponse {
    match clear_uploads_disk(&state.paths) {
        Ok(removed) => Json(json!({ "ok": true, "removed": removed, "bytes": 0 })).into_response(),
        Err(e) => (StatusCode::INTERNAL_SERVER_ERROR, Json(json!({ "error": e.to_string() }))).into_response(),
    }
}
