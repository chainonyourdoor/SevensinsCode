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
    let mut primary: Option<(String, Option<String>, Vec<u8>)> = None;
    let mut model_copy: Option<(String, Option<String>, Vec<u8>)> = None;

    while let Ok(Some(field)) = multipart.next_field().await {
        let field_name = field.name().unwrap_or("file").to_string();
        let filename = field.file_name().unwrap_or("upload.bin").to_string();
        let field_mime = field.content_type().map(|s| s.to_string());
        let Ok(bytes) = field.bytes().await else {
            return (StatusCode::BAD_REQUEST, Json(json!({ "error": "Failed reading upload" }))).into_response();
        };
        if field_name == "model_file" {
            model_copy = Some((filename, field_mime, bytes.to_vec()));
        } else if primary.is_none() {
            primary = Some((filename, field_mime, bytes.to_vec()));
        }
    }

    let Some((filename, field_mime, bytes)) = primary else {
        return (StatusCode::BAD_REQUEST, Json(json!({ "error": "No file field in multipart upload" }))).into_response();
    };

    let att_id = format!("att-{}", &uuid::Uuid::new_v4().to_string()[..10]);
    let clean_name = safe_upload_name(&filename);
    let saved_name = format!("{att_id}-{clean_name}");
    let dest = state.paths.uploads_dir().join(&saved_name);
    if let Err(e) = atomic_write(&dest, &bytes, 0o600) {
        return (StatusCode::INTERNAL_SERVER_ERROR, Json(json!({ "error": e.to_string() }))).into_response();
    }

    let (ext_kind, ext_mime) = classify_extension(&filename);
    let (kind, mime) = if ext_kind == "FILE" && ext_mime == "application/octet-stream" {
        match field_mime.as_deref() {
            Some(m) if m.starts_with("image/") => ("IMAGE", m.to_string()),
            Some(m) if m.starts_with("video/") => ("VIDEO", m.to_string()),
            Some(m) if m.starts_with("audio/") => ("AUDIO", m.to_string()),
            Some("application/pdf") => ("PDF", "application/pdf".to_string()),
            Some(m) if !m.is_empty() => (ext_kind, m.to_string()),
            _ => (ext_kind, ext_mime.to_string()),
        }
    } else {
        (ext_kind, ext_mime.to_string())
    };

    let (model_path, model_mime_type) = if let Some((m_name, m_mime, m_bytes)) = model_copy {
        if !m_bytes.is_empty() && kind == "IMAGE" {
            let model_dir = state.paths.uploads_dir().join(".model");
            let _ = std::fs::create_dir_all(&model_dir);
            let m_saved = format!("{att_id}-{}", safe_upload_name(&m_name));
            let m_dest = model_dir.join(&m_saved);
            if atomic_write(&m_dest, &m_bytes, 0o600).is_ok() {
                let resolved_m_mime = m_mime
                    .filter(|s| s.starts_with("image/"))
                    .unwrap_or_else(|| classify_extension(&m_name).1.to_string());
                (Some(m_dest.to_string_lossy().to_string()), Some(resolved_m_mime))
            } else {
                (None, None)
            }
        } else {
            (None, None)
        }
    } else {
        (None, None)
    };

    Json(json!({
        "id": att_id,
        "name": filename,
        "saved_name": saved_name,
        "path": dest.to_string_lossy(),
        "mime_type": mime,
        "size": bytes.len(),
        "kind": kind,
        "preview_url": format!("/api/uploads/{saved_name}"),
        "model_path": model_path,
        "model_mime_type": model_mime_type
    }))
    .into_response()
}

pub(super) async fn get_upload_file(
    State(state): State<AppState>,
    AxumPath(name): AxumPath<String>,
) -> impl IntoResponse {
    if name.is_empty() || name.contains('/') || name.contains('\\') || name.contains("..") {
        return (StatusCode::BAD_REQUEST, "Invalid name").into_response();
    }
    let path = state.paths.uploads_dir().join(&name);
    let (_, content_type) = classify_extension(&name);
    match std::fs::read(&path) {
        Ok(bytes) => (
            [
                (header::CONTENT_TYPE, content_type),
                (header::CACHE_CONTROL, "private, max-age=31536000, immutable"),
            ],
            bytes,
        )
            .into_response(),
        Err(_) => (StatusCode::NOT_FOUND, "Not found").into_response(),
    }
}

pub(super) async fn clear_uploads(State(state): State<AppState>) -> impl IntoResponse {
    match clear_uploads_disk(&state.paths) {
        Ok(removed) => Json(json!({ "ok": true, "removed": removed, "bytes": 0 })).into_response(),
        Err(e) => (StatusCode::INTERNAL_SERVER_ERROR, Json(json!({ "error": e.to_string() }))).into_response(),
    }
}

#[derive(Deserialize)]
pub(super) struct WorkspaceExecBody {
    cwd: Option<String>,
    command: String,
    timeout_secs: Option<u64>,
}

pub(super) async fn exec_workspace_command_route(
    State(state): State<AppState>,
    Json(body): Json<WorkspaceExecBody>,
) -> impl IntoResponse {
    let cmd = body.command.trim();
    if cmd.is_empty() {
        return (StatusCode::BAD_REQUEST, Json(json!({ "error": "command is required" }))).into_response();
    }
    let cwd = body
        .cwd
        .as_deref()
        .map(str::trim)
        .filter(|s| !s.is_empty() && std::path::Path::new(s).is_dir())
        .map(PathBuf::from)
        .unwrap_or_else(|| state.paths.default_workspace());
    let timeout_secs = body.timeout_secs.unwrap_or(180).clamp(5, 600);
    let started = std::time::Instant::now();
    let child_fut = tokio::process::Command::new("sh")
        .arg("-lc")
        .arg(cmd)
        .current_dir(&cwd)
        .output();
    match tokio::time::timeout(std::time::Duration::from_secs(timeout_secs), child_fut).await {
        Ok(Ok(out)) => {
            let code = out.status.code().unwrap_or(-1);
            let stdout = String::from_utf8_lossy(&out.stdout).chars().take(24_000).collect::<String>();
            let stderr = String::from_utf8_lossy(&out.stderr).chars().take(12_000).collect::<String>();
            Json(json!({
                "ok": code == 0,
                "exit_code": code,
                "cwd": cwd.to_string_lossy(),
                "stdout": stdout,
                "stderr": stderr,
                "duration_ms": started.elapsed().as_millis() as u64
            }))
            .into_response()
        }
        Ok(Err(e)) => (StatusCode::INTERNAL_SERVER_ERROR, Json(json!({ "error": e.to_string() }))).into_response(),
        Err(_) => (StatusCode::REQUEST_TIMEOUT, Json(json!({ "error": format!("Command timed out after {timeout_secs}s") }))).into_response(),
    }
}

fn resolve_git_root(state: &AppState, root: Option<&str>) -> PathBuf {
    root.map(str::trim)
        .filter(|s| !s.is_empty() && std::path::Path::new(s).is_dir())
        .map(PathBuf::from)
        .unwrap_or_else(|| state.paths.default_workspace())
}

pub(super) async fn git_log_route(
    State(state): State<AppState>,
    Query(q): Query<GitQuery>,
) -> impl IntoResponse {
    let base = resolve_git_root(&state, q.root.as_deref());
    let out = tokio::process::Command::new("git")
        .args(["-C", &base.to_string_lossy(), "log", "-n", "20", "--pretty=format:%h|%an|%ar|%s"])
        .output()
        .await;
    match out {
        Ok(o) if o.status.success() => {
            let commits: Vec<serde_json::Value> = String::from_utf8_lossy(&o.stdout)
                .lines()
                .filter_map(|line| {
                    let mut parts = line.splitn(4, '|');
                    let hash = parts.next()?.trim().to_string();
                    let author = parts.next().unwrap_or("").trim().to_string();
                    let rel = parts.next().unwrap_or("").trim().to_string();
                    let subject = parts.next().unwrap_or("").trim().to_string();
                    Some(json!({ "hash": hash, "author": author, "relative_time": rel, "subject": subject }))
                })
                .collect();
            Json(json!({ "ok": true, "commits": commits })).into_response()
        }
        Ok(o) => Json(json!({ "ok": false, "commits": [], "error": String::from_utf8_lossy(&o.stderr).trim() })).into_response(),
        Err(e) => (StatusCode::INTERNAL_SERVER_ERROR, Json(json!({ "error": e.to_string() }))).into_response(),
    }
}

#[derive(Deserialize)]
pub(super) struct GitCommitBody {
    root: Option<String>,
    message: String,
    #[serde(default = "default_true_ws")]
    stage_all: bool,
}

fn default_true_ws() -> bool { true }

pub(super) async fn git_commit_route(
    State(state): State<AppState>,
    Json(body): Json<GitCommitBody>,
) -> impl IntoResponse {
    let msg = body.message.trim();
    if msg.is_empty() {
        return (StatusCode::BAD_REQUEST, Json(json!({ "error": "Commit message is required" }))).into_response();
    }
    let base = resolve_git_root(&state, body.root.as_deref());
    let base_s = base.to_string_lossy().to_string();
    if body.stage_all {
        let _ = tokio::process::Command::new("git").args(["-C", &base_s, "add", "-A"]).output().await;
    }
    match tokio::process::Command::new("git")
        .args(["-C", &base_s, "commit", "--no-gpg-sign", "-m", msg])
        .output()
        .await
    {
        Ok(o) if o.status.success() => Json(json!({
            "ok": true,
            "output": String::from_utf8_lossy(&o.stdout).trim()
        })).into_response(),
        Ok(o) => {
            let err = format!(
                "{}\n{}",
                String::from_utf8_lossy(&o.stderr).trim(),
                String::from_utf8_lossy(&o.stdout).trim()
            );
            (StatusCode::BAD_REQUEST, Json(json!({ "error": err.trim() }))).into_response()
        }
        Err(e) => (StatusCode::INTERNAL_SERVER_ERROR, Json(json!({ "error": e.to_string() }))).into_response(),
    }
}

#[derive(Deserialize, Default)]
pub(super) struct GitSyncBody {
    root: Option<String>,
    remote: Option<String>,
    branch: Option<String>,
}

pub(super) async fn git_push_route(
    State(state): State<AppState>,
    Json(body): Json<GitSyncBody>,
) -> impl IntoResponse {
    let base = resolve_git_root(&state, body.root.as_deref());
    let base_s = base.to_string_lossy().to_string();
    let mut args = vec!["-C".to_string(), base_s, "push".to_string()];
    if let Some(r) = body.remote.as_deref().map(str::trim).filter(|s| !s.is_empty()) {
        args.push(r.to_string());
        if let Some(b) = body.branch.as_deref().map(str::trim).filter(|s| !s.is_empty()) {
            args.push(b.to_string());
        }
    }
    match tokio::process::Command::new("git").args(&args).output().await {
        Ok(o) if o.status.success() => Json(json!({
            "ok": true,
            "output": format!("{}\n{}", String::from_utf8_lossy(&o.stdout).trim(), String::from_utf8_lossy(&o.stderr).trim()).trim()
        })).into_response(),
        Ok(o) => (StatusCode::BAD_REQUEST, Json(json!({ "error": String::from_utf8_lossy(&o.stderr).trim() }))).into_response(),
        Err(e) => (StatusCode::INTERNAL_SERVER_ERROR, Json(json!({ "error": e.to_string() }))).into_response(),
    }
}

pub(super) async fn git_pull_route(
    State(state): State<AppState>,
    Json(body): Json<GitSyncBody>,
) -> impl IntoResponse {
    let base = resolve_git_root(&state, body.root.as_deref());
    let base_s = base.to_string_lossy().to_string();
    match tokio::process::Command::new("git").args(["-C", &base_s, "pull", "--ff-only"]).output().await {
        Ok(o) if o.status.success() => Json(json!({
            "ok": true,
            "output": String::from_utf8_lossy(&o.stdout).trim()
        })).into_response(),
        Ok(o) => (StatusCode::BAD_REQUEST, Json(json!({ "error": String::from_utf8_lossy(&o.stderr).trim() }))).into_response(),
        Err(e) => (StatusCode::INTERNAL_SERVER_ERROR, Json(json!({ "error": e.to_string() }))).into_response(),
    }
}

#[derive(Debug, Clone, serde::Serialize, Deserialize)]
struct SshHostRecord {
    id: String,
    name: String,
    host: String,
    #[serde(default = "default_ssh_port")]
    port: u16,
    user: String,
    #[serde(default)]
    remote_path: String,
    #[serde(default)]
    identity_file: String,
}

fn default_ssh_port() -> u16 { 22 }

fn ssh_hosts_path(state: &AppState) -> PathBuf {
    state.paths.data_dir.join("ssh_hosts.json")
}

fn load_ssh_hosts(state: &AppState) -> Vec<SshHostRecord> {
    std::fs::read_to_string(ssh_hosts_path(state))
        .ok()
        .and_then(|raw| serde_json::from_str::<Vec<SshHostRecord>>(&raw).ok())
        .unwrap_or_default()
}

fn save_ssh_hosts(state: &AppState, hosts: &[SshHostRecord]) -> Result<(), String> {
    let raw = serde_json::to_string_pretty(hosts).map_err(|e| e.to_string())?;
    atomic_write(&ssh_hosts_path(state), raw.as_bytes(), 0o600).map_err(|e| e.to_string())
}

pub(super) async fn list_ssh_hosts_route(State(state): State<AppState>) -> impl IntoResponse {
    Json(json!({ "ok": true, "hosts": load_ssh_hosts(&state) }))
}

#[derive(Deserialize)]
pub(super) struct UpsertSshHostBody {
    id: Option<String>,
    name: String,
    host: String,
    #[serde(default = "default_ssh_port")]
    port: u16,
    user: String,
    #[serde(default)]
    remote_path: String,
    #[serde(default)]
    identity_file: String,
}

pub(super) async fn upsert_ssh_host_route(
    State(state): State<AppState>,
    Json(body): Json<UpsertSshHostBody>,
) -> impl IntoResponse {
    if body.name.trim().is_empty() || body.host.trim().is_empty() || body.user.trim().is_empty() {
        return (StatusCode::BAD_REQUEST, Json(json!({ "error": "name, host, and user are required" }))).into_response();
    }
    let mut hosts = load_ssh_hosts(&state);
    let id = body
        .id
        .as_deref()
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .map(String::from)
        .unwrap_or_else(|| format!("ssh-{}", &uuid::Uuid::new_v4().to_string()[..8]));
    let rec = SshHostRecord {
        id: id.clone(),
        name: body.name.trim().to_string(),
        host: body.host.trim().to_string(),
        port: if body.port == 0 { 22 } else { body.port },
        user: body.user.trim().to_string(),
        remote_path: body.remote_path.trim().to_string(),
        identity_file: body.identity_file.trim().to_string(),
    };
    if let Some(slot) = hosts.iter_mut().find(|h| h.id == id) {
        *slot = rec;
    } else {
        hosts.push(rec);
    }
    match save_ssh_hosts(&state, &hosts) {
        Ok(()) => Json(json!({ "ok": true, "hosts": hosts })).into_response(),
        Err(e) => (StatusCode::INTERNAL_SERVER_ERROR, Json(json!({ "error": e }))).into_response(),
    }
}

pub(super) async fn delete_ssh_host_route(
    State(state): State<AppState>,
    AxumPath(id): AxumPath<String>,
) -> impl IntoResponse {
    let mut hosts = load_ssh_hosts(&state);
    hosts.retain(|h| h.id != id);
    match save_ssh_hosts(&state, &hosts) {
        Ok(()) => Json(json!({ "ok": true, "hosts": hosts })).into_response(),
        Err(e) => (StatusCode::INTERNAL_SERVER_ERROR, Json(json!({ "error": e }))).into_response(),
    }
}

pub(super) async fn test_ssh_host_route(
    State(state): State<AppState>,
    AxumPath(id): AxumPath<String>,
) -> impl IntoResponse {
    let hosts = load_ssh_hosts(&state);
    let Some(h) = hosts.into_iter().find(|x| x.id == id) else {
        return (StatusCode::NOT_FOUND, Json(json!({ "error": "SSH host not found" }))).into_response();
    };
    let mut cmd = tokio::process::Command::new("ssh");
    cmd.args([
        "-o", "BatchMode=yes",
        "-o", "ConnectTimeout=6",
        "-o", "StrictHostKeyChecking=accept-new",
        "-p", &h.port.to_string(),
    ]);
    if !h.identity_file.is_empty() {
        cmd.args(["-i", &h.identity_file]);
    }
    cmd.arg(format!("{}@{}", h.user, h.host));
    cmd.arg("uname -a");
    match tokio::time::timeout(std::time::Duration::from_secs(10), cmd.output()).await {
        Ok(Ok(o)) if o.status.success() => Json(json!({
            "ok": true,
            "message": String::from_utf8_lossy(&o.stdout).trim()
        })).into_response(),
        Ok(Ok(o)) => Json(json!({
            "ok": false,
            "message": String::from_utf8_lossy(&o.stderr).trim()
        })).into_response(),
        Ok(Err(e)) => Json(json!({ "ok": false, "message": e.to_string() })).into_response(),
        Err(_) => Json(json!({ "ok": false, "message": "SSH connection timed out" })).into_response(),
    }
}
