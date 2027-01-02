use crate::config::{atomic_write, DaemonPaths};
use serde::{Deserialize, Serialize};
use std::fs;
use std::os::unix::fs::PermissionsExt;
use std::path::{Path, PathBuf};
use std::time::UNIX_EPOCH;

const MAX_PREVIEW_BYTES: usize = 256 * 1024;
const MAX_EDIT_BYTES: usize = 2 * 1024 * 1024;
const MEMORY_START: &str = "<!-- SEVENSINS_MEMORY_START -->";
const MEMORY_END: &str = "<!-- SEVENSINS_MEMORY_END -->";

const PROTECTED_PATHS: &[&str] = &[
    "/",
    "/bin",
    "/boot",
    "/dev",
    "/etc",
    "/home",
    "/lib",
    "/lib64",
    "/mnt",
    "/mnt/android",
    "/opt",
    "/proc",
    "/root",
    "/root/workspace",
    "/run",
    "/sbin",
    "/srv",
    "/storage",
    "/storage/emulated",
    "/storage/emulated/0",
    "/sys",
    "/tmp",
    "/usr",
    "/var",
];

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct DirEntryItem {
    pub name: String,
    pub path: String,
    pub is_dir: bool,
    pub size: u64,
    #[serde(default)]
    pub modified_at: i64,
    #[serde(default)]
    pub is_symlink: bool,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct DirListing {
    pub current: String,
    pub parent: Option<String>,
    pub entries: Vec<DirEntryItem>,
    pub quick_paths: Vec<DirEntryItem>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct FilePreview {
    pub path: String,
    pub name: String,
    pub kind: String,
    pub mime_type: String,
    pub size: u64,
    pub content: String,
    pub truncated: bool,
    pub error: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
pub struct FileMatchItem {
    pub rel: String,
    pub path: String,
    pub is_dir: bool,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
pub struct GitFileChange {
    pub path: String,
    pub status: String,
    pub added: u32,
    pub deleted: u32,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct GitStatusSnapshot {
    pub is_git: bool,
    pub root: String,
    pub branch: String,
    pub files: Vec<GitFileChange>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct GitDiffSnapshot {
    pub path: String,
    pub diff: String,
    pub truncated: bool,
}

pub fn get_git_status(paths: &DaemonPaths, root: Option<&str>) -> GitStatusSnapshot {
    let base = root
        .map(str::trim)
        .filter(|s| !s.is_empty() && Path::new(s).is_dir())
        .map(PathBuf::from)
        .unwrap_or_else(|| paths.default_workspace());
    let base_str = base.to_string_lossy().to_string();

    let top = std::process::Command::new("git")
        .args(["-C", &base_str, "rev-parse", "--show-toplevel"])
        .output();
    let Ok(top_out) = top else {
        return GitStatusSnapshot {
            is_git: false,
            root: base_str,
            branch: String::new(),
            files: Vec::new(),
        };
    };
    if !top_out.status.success() {
        return GitStatusSnapshot {
            is_git: false,
            root: base_str,
            branch: String::new(),
            files: Vec::new(),
        };
    }
    let repo_root = String::from_utf8_lossy(&top_out.stdout).trim().to_string();
    let branch = std::process::Command::new("git")
        .args(["-C", &repo_root, "rev-parse", "--abbrev-ref", "HEAD"])
        .output()
        .ok()
        .filter(|o| o.status.success())
        .map(|o| String::from_utf8_lossy(&o.stdout).trim().to_string())
        .unwrap_or_default();

    let mut stats: std::collections::HashMap<String, (u32, u32)> = std::collections::HashMap::new();
    for extra in [&["diff", "--numstat"][..], &["diff", "--cached", "--numstat"][..]] {
        if let Ok(out) = std::process::Command::new("git")
            .arg("-C")
            .arg(&repo_root)
            .args(extra)
            .output()
        {
            if out.status.success() {
                for line in String::from_utf8_lossy(&out.stdout).lines() {
                    let parts: Vec<&str> = line.split('\t').collect();
                    if parts.len() >= 3 {
                        let a = parts[0].parse::<u32>().unwrap_or(0);
                        let d = parts[1].parse::<u32>().unwrap_or(0);
                        let entry = stats.entry(parts[2].to_string()).or_insert((0, 0));
                        entry.0 = entry.0.saturating_add(a);
                        entry.1 = entry.1.saturating_add(d);
                    }
                }
            }
        }
    }

    let mut files = Vec::new();
    if let Ok(out) = std::process::Command::new("git")
        .args(["-C", &repo_root, "status", "--porcelain=v1", "-uall"])
        .output()
    {
        if out.status.success() {
            for line in String::from_utf8_lossy(&out.stdout).lines() {
                if line.len() < 4 {
                    continue;
                }
                let code = line[..2].trim().to_string();
                let mut rel = line[3..].trim().to_string();
                if let Some((_, rhs)) = rel.split_once(" -> ") {
                    rel = rhs.to_string();
                }
                rel = rel.trim_matches('"').to_string();
                let (added, deleted) = stats.get(&rel).copied().unwrap_or((0, 0));
                files.push(GitFileChange {
                    path: rel,
                    status: if code.is_empty() { "M".to_string() } else { code },
                    added,
                    deleted,
                });
            }
        }
    }
    files.truncate(120);

    GitStatusSnapshot {
        is_git: true,
        root: repo_root,
        branch,
        files,
    }
}

pub fn get_git_diff(paths: &DaemonPaths, root: Option<&str>, rel_path: &str) -> Result<GitDiffSnapshot, String> {
    let clean = rel_path.trim();
    if clean.is_empty() || clean.starts_with('/') || clean.contains("..") {
        return Err("Invalid file path".to_string());
    }
    let status = get_git_status(paths, root);
    if !status.is_git {
        return Err("Workspace is not a Git repository".to_string());
    }
    let repo_root = status.root;

    let mut combined = String::new();
    for args in [
        vec!["-C", &repo_root, "diff", "--no-color", "--", clean],
        vec!["-C", &repo_root, "diff", "--cached", "--no-color", "--", clean],
    ] {
        if let Ok(out) = std::process::Command::new("git").args(&args).output() {
            if out.status.success() {
                let s = String::from_utf8_lossy(&out.stdout);
                if !s.trim().is_empty() {
                    if !combined.is_empty() {
                        combined.push('\n');
                    }
                    combined.push_str(&s);
                }
            }
        }
    }

    // Untracked file fallback: format as synthetic added-file unified diff
    if combined.trim().is_empty() {
        let full = Path::new(&repo_root).join(clean);
        if full.is_file() {
            if let Ok(raw) = fs::read(&full) {
                let text = String::from_utf8_lossy(&raw);
                let mut syn = format!("--- /dev/null\n+++ b/{clean}\n@@ -0,0 +1,{} @@\n", text.lines().count());
                for line in text.lines().take(400) {
                    syn.push('+');
                    syn.push_str(line);
                    syn.push('\n');
                }
                combined = syn;
            }
        }
    }

    let max_bytes = 128 * 1024;
    let truncated = combined.len() > max_bytes;
    if truncated {
        let mut end = max_bytes;
        while end > 0 && !combined.is_char_boundary(end) {
            end -= 1;
        }
        combined.truncate(end);
    }

    Ok(GitDiffSnapshot {
        path: clean.to_string(),
        diff: combined,
        truncated,
    })
}

const SEARCH_IGNORE_DIRS: &[&str] = &[
    ".git",
    "node_modules",
    "target",
    "build",
    ".gradle",
    "__pycache__",
    ".venv",
    "venv",
    "dist",
    ".next",
    ".cache",
    "out",
];

pub fn search_workspace_files(
    paths: &DaemonPaths,
    root: Option<&str>,
    query: &str,
    limit: usize,
) -> Vec<FileMatchItem> {
    let base = root
        .map(str::trim)
        .filter(|s| !s.is_empty() && Path::new(s).is_dir())
        .map(PathBuf::from)
        .unwrap_or_else(|| paths.default_workspace());
    if !base.is_dir() {
        return Vec::new();
    }
    let q = query.trim().to_ascii_lowercase();
    let max_results = limit.clamp(1, 30);
    let max_visited = 2500usize;
    let mut visited = 0usize;
    let mut candidates: Vec<(u8, String, FileMatchItem)> = Vec::new();
    let mut stack: Vec<(PathBuf, usize)> = vec![(base.clone(), 0)];

    while let Some((dir, depth)) = stack.pop() {
        if visited >= max_visited || depth > 5 {
            continue;
        }
        let Ok(entries) = fs::read_dir(&dir) else {
            continue;
        };
        for entry in entries.flatten() {
            visited += 1;
            if visited >= max_visited {
                break;
            }
            let name = entry.file_name().to_string_lossy().to_string();
            if name.starts_with('.') && !q.starts_with('.') && !q.contains("/.") {
                continue;
            }
            let p = entry.path();
            let Ok(ft) = entry.file_type() else {
                continue;
            };
            if ft.is_symlink() {
                continue;
            }
            let is_dir = ft.is_dir();
            if is_dir && SEARCH_IGNORE_DIRS.contains(&name.as_str()) {
                continue;
            }
            let Ok(rel_path) = p.strip_prefix(&base) else {
                continue;
            };
            let rel = rel_path.to_string_lossy().replace('\\', "/");
            let rel_lower = rel.to_ascii_lowercase();
            let name_lower = name.to_ascii_lowercase();

            let rank = if q.is_empty() {
                if depth == 0 { Some(if is_dir { 1 } else { 0 }) } else { None }
            } else if name_lower.starts_with(&q) {
                Some(0)
            } else if name_lower.contains(&q) {
                Some(1)
            } else if rel_lower.contains(&q) {
                Some(2)
            } else {
                None
            };

            if let Some(r) = rank {
                candidates.push((
                    r,
                    rel_lower,
                    FileMatchItem {
                        rel,
                        path: p.to_string_lossy().to_string(),
                        is_dir,
                    },
                ));
            }
            if is_dir && depth < 5 && (!q.is_empty() || depth < 1) {
                stack.push((p, depth + 1));
            }
        }
    }

    candidates.sort_by(|a, b| a.0.cmp(&b.0).then_with(|| a.1.len().cmp(&b.1.len())).then_with(|| a.1.cmp(&b.1)));
    candidates
        .into_iter()
        .take(max_results)
        .map(|(_, _, item)| item)
        .collect()
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct MemoryItem {
    pub id: String,
    pub text: String,
    pub created_at: i64,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct MemoryState {
    pub enabled: bool,
    pub items: Vec<MemoryItem>,
}

impl Default for MemoryState {
    fn default() -> Self {
        Self {
            enabled: true,
            items: Vec::new(),
        }
    }
}

fn validate_entry_name(raw: &str) -> Result<&str, String> {
    let name = raw.trim();
    if name.is_empty()
        || name == "."
        || name == ".."
        || name.len() > 255
        || name.contains('/')
        || name.contains('\\')
        || name.contains('\0')
        || name.chars().any(char::is_control)
    {
        return Err("Invalid file or folder name".to_string());
    }
    Ok(name)
}

fn normalize_path_str(p: &Path) -> String {
    let s = p.to_string_lossy();
    if s.len() > 1 {
        s.trim_end_matches('/').to_string()
    } else {
        s.to_string()
    }
}

fn is_protected_path(path: &Path, is_symlink: bool) -> bool {
    let raw = normalize_path_str(path);
    if PROTECTED_PATHS.contains(&raw.as_str()) {
        return true;
    }
    if !is_symlink {
        if let Ok(canon) = fs::canonicalize(path) {
            let cs = normalize_path_str(&canon);
            if PROTECTED_PATHS.contains(&cs.as_str()) {
                return true;
            }
        }
    }
    false
}

pub fn list_directory(paths: &DaemonPaths, requested: Option<&str>, show_hidden: bool) -> DirListing {
    let target = requested
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .map(PathBuf::from)
        .filter(|p| p.is_dir())
        .unwrap_or_else(|| paths.default_workspace());

    let canonical = fs::canonicalize(&target).unwrap_or(target);
    let mut entries = Vec::new();
    if let Ok(rd) = fs::read_dir(&canonical) {
        for item in rd.flatten() {
            let path = item.path();
            let name = item.file_name().to_string_lossy().to_string();
            if !show_hidden && name.starts_with('.') {
                continue;
            }
            let sym_meta = match fs::symlink_metadata(&path) {
                Ok(m) => m,
                Err(_) => continue,
            };
            let is_symlink = sym_meta.file_type().is_symlink();
            let meta = fs::metadata(&path).unwrap_or(sym_meta);
            let modified_at = meta
                .modified()
                .ok()
                .and_then(|t| t.duration_since(UNIX_EPOCH).ok())
                .map(|d| d.as_secs() as i64)
                .unwrap_or(0);
            entries.push(DirEntryItem {
                name,
                path: path.to_string_lossy().to_string(),
                is_dir: meta.is_dir(),
                size: if meta.is_dir() { 0 } else { meta.len() },
                modified_at,
                is_symlink,
            });
        }
    }

    entries.sort_by(|a, b| {
        b.is_dir
            .cmp(&a.is_dir)
            .then_with(|| a.name.to_ascii_lowercase().cmp(&b.name.to_ascii_lowercase()))
    });

    let parent = canonical
        .parent()
        .map(|p| p.to_string_lossy().to_string())
        .filter(|p| !p.is_empty() && p != &canonical.to_string_lossy());

    let mut quick_paths = Vec::new();
    let ws_dir = paths.home_dir.join("workspace");
    let _ = fs::create_dir_all(&ws_dir);
    let android_root = if Path::new("/mnt/android").is_dir() {
        Some(PathBuf::from("/mnt/android"))
    } else if Path::new("/storage/emulated/0").is_dir() {
        Some(PathBuf::from("/storage/emulated/0"))
    } else {
        None
    };

    let mut candidates: Vec<(&str, PathBuf)> = vec![
        ("Workspace", ws_dir),
        ("Linux Home", paths.home_dir.clone()),
    ];
    if let Some(ar) = android_root {
        let dl = ar.join("Download");
        candidates.push(("Android Storage", ar));
        if dl.is_dir() {
            candidates.push(("Downloads", dl));
        }
    }
    candidates.push(("Root", PathBuf::from("/")));

    for (label, p) in candidates {
        if p.is_dir() {
            quick_paths.push(DirEntryItem {
                name: label.to_string(),
                path: p.to_string_lossy().to_string(),
                is_dir: true,
                size: 0,
                modified_at: 0,
                is_symlink: false,
            });
        }
    }

    DirListing {
        current: canonical.to_string_lossy().to_string(),
        parent,
        entries,
        quick_paths,
    }
}

pub fn create_directory(parent: &str, name: &str) -> Result<String, String> {
    let clean_name = validate_entry_name(name)?;
    let parent_path = PathBuf::from(parent.trim());
    if !parent_path.is_dir() {
        return Err("Parent directory does not exist".to_string());
    }
    let target = parent_path.join(clean_name);
    if target.exists() || fs::symlink_metadata(&target).is_ok() {
        return Err(format!("'{clean_name}' already exists"));
    }
    fs::create_dir(&target).map_err(|e| format!("Failed to create folder: {e}"))?;
    Ok(target.to_string_lossy().to_string())
}

pub fn create_file(parent: &str, name: &str, content: &str) -> Result<String, String> {
    let clean_name = validate_entry_name(name)?;
    let parent_path = PathBuf::from(parent.trim());
    if !parent_path.is_dir() {
        return Err("Parent directory does not exist".to_string());
    }
    if content.len() > MAX_EDIT_BYTES {
        return Err("File content exceeds 2 MB limit".to_string());
    }
    let target = parent_path.join(clean_name);
    if target.exists() || fs::symlink_metadata(&target).is_ok() {
        return Err(format!("'{clean_name}' already exists"));
    }
    atomic_write(&target, content.as_bytes(), 0o644)
        .map_err(|e| format!("Failed to create file: {e}"))?;
    Ok(target.to_string_lossy().to_string())
}

pub fn write_text_file(raw_path: &str, content: &str) -> Result<(), String> {
    let cleaned = raw_path.strip_prefix("file://").unwrap_or(raw_path).trim();
    if cleaned.is_empty() {
        return Err("File path is empty".to_string());
    }
    if content.len() > MAX_EDIT_BYTES {
        return Err("File content exceeds 2 MB editor limit".to_string());
    }
    let path = PathBuf::from(cleaned);
    if path.is_dir() {
        return Err("Cannot write text to a directory".to_string());
    }
    let mode = fs::metadata(&path)
        .map(|m| m.permissions().mode() & 0o777)
        .unwrap_or(0o644);
    atomic_write(&path, content.as_bytes(), mode)
        .map_err(|e| format!("Failed to save file: {e}"))
}

pub fn rename_fs_entry(raw_path: &str, new_name: &str) -> Result<String, String> {
    let clean_name = validate_entry_name(new_name)?;
    let cleaned = raw_path.strip_prefix("file://").unwrap_or(raw_path).trim();
    if cleaned.is_empty() {
        return Err("Source path is empty".to_string());
    }
    let old_path = PathBuf::from(cleaned);
    let Ok(sym_meta) = fs::symlink_metadata(&old_path) else {
        return Err("Item not found".to_string());
    };
    if is_protected_path(&old_path, sym_meta.file_type().is_symlink()) {
        return Err("System directory cannot be renamed".to_string());
    }
    let Some(parent) = old_path.parent() else {
        return Err("Cannot rename root path".to_string());
    };
    let new_path = parent.join(clean_name);
    if old_path == new_path {
        return Ok(new_path.to_string_lossy().to_string());
    }
    if new_path.exists() || fs::symlink_metadata(&new_path).is_ok() {
        return Err(format!("'{clean_name}' already exists"));
    }
    fs::rename(&old_path, &new_path).map_err(|e| format!("Failed to rename: {e}"))?;
    Ok(new_path.to_string_lossy().to_string())
}

pub fn delete_fs_entry(raw_path: &str) -> Result<(), String> {
    let cleaned = raw_path.strip_prefix("file://").unwrap_or(raw_path).trim();
    if cleaned.is_empty() {
        return Err("Path is empty".to_string());
    }
    let path = PathBuf::from(cleaned);
    let sym_meta = fs::symlink_metadata(&path).map_err(|_| "Item not found".to_string())?;
    if is_protected_path(&path, sym_meta.file_type().is_symlink()) {
        return Err("Protected system path cannot be deleted".to_string());
    }
    if sym_meta.file_type().is_symlink() || sym_meta.is_file() {
        fs::remove_file(&path).map_err(|e| format!("Failed to delete file: {e}"))
    } else if sym_meta.is_dir() {
        fs::remove_dir_all(&path).map_err(|e| format!("Failed to delete folder: {e}"))
    } else {
        fs::remove_file(&path).map_err(|e| format!("Failed to delete entry: {e}"))
    }
}

pub fn safe_upload_name(name: &str) -> String {
    name.chars()
        .map(|c| if c.is_ascii_alphanumeric() || matches!(c, '.' | '-' | '_') { c } else { '_' })
        .collect::<String>()
        .replace("..", "_")
}

pub fn classify_extension(name: &str) -> (&'static str, &'static str) {
    let ext = Path::new(name)
        .extension()
        .and_then(|e| e.to_str())
        .unwrap_or("")
        .to_ascii_lowercase();
    match ext.as_str() {
        "png" => ("IMAGE", "image/png"),
        "jpg" | "jpeg" => ("IMAGE", "image/jpeg"),
        "webp" => ("IMAGE", "image/webp"),
        "gif" => ("IMAGE", "image/gif"),
        "bmp" => ("IMAGE", "image/bmp"),
        "heic" | "heif" => ("IMAGE", "image/heic"),
        "svg" => ("IMAGE", "image/svg+xml"),
        "mp4" | "m4v" => ("VIDEO", "video/mp4"),
        "mov" => ("VIDEO", "video/quicktime"),
        "webm" => ("VIDEO", "video/webm"),
        "mkv" => ("VIDEO", "video/x-matroska"),
        "3gp" => ("VIDEO", "video/3gpp"),
        "mp3" => ("AUDIO", "audio/mpeg"),
        "wav" => ("AUDIO", "audio/wav"),
        "m4a" => ("AUDIO", "audio/mp4"),
        "ogg" => ("AUDIO", "audio/ogg"),
        "pdf" => ("PDF", "application/pdf"),
        "json" => ("FILE", "application/json"),
        "md" => ("FILE", "text/markdown"),
        "txt" | "log" | "sh" | "kt" | "java" | "py" | "rs" | "ts" | "tsx" | "js" | "jsx"
        | "c" | "h" | "cpp" | "toml" | "yaml" | "yml" | "xml" | "html" | "css" | "sql"
        | "conf" | "cfg" | "ini" => ("FILE", "text/plain"),
        _ => ("FILE", "application/octet-stream"),
    }
}

pub fn read_file_preview(raw_path: &str) -> FilePreview {
    let cleaned = raw_path.strip_prefix("file://").unwrap_or(raw_path).trim();
    let path = PathBuf::from(cleaned);
    let name = path
        .file_name()
        .and_then(|n| n.to_str())
        .unwrap_or(cleaned)
        .to_string();
    let (kind, mime_type) = classify_extension(&name);

    let meta = match fs::metadata(&path) {
        Ok(m) if m.is_file() => m,
        Ok(_) => {
            return FilePreview {
                path: cleaned.to_string(),
                name,
                kind: kind.to_string(),
                mime_type: mime_type.to_string(),
                size: 0,
                content: String::new(),
                truncated: false,
                error: Some("Path is a directory".to_string()),
            };
        }
        Err(e) => {
            return FilePreview {
                path: cleaned.to_string(),
                name,
                kind: kind.to_string(),
                mime_type: mime_type.to_string(),
                size: 0,
                content: String::new(),
                truncated: false,
                error: Some(format!("Cannot read file: {e}")),
            };
        }
    };

    let size = meta.len();
    if matches!(kind, "IMAGE" | "VIDEO" | "AUDIO" | "PDF") {
        return FilePreview {
            path: cleaned.to_string(),
            name,
            kind: kind.to_string(),
            mime_type: mime_type.to_string(),
            size,
            content: String::new(),
            truncated: false,
            error: None,
        };
    }

    let mut buf = Vec::new();
    match fs::File::open(&path) {
        Ok(mut f) => {
            use std::io::Read;
            let mut take = f.by_ref().take((MAX_PREVIEW_BYTES + 1) as u64);
            if let Err(e) = take.read_to_end(&mut buf) {
                return FilePreview {
                    path: cleaned.to_string(),
                    name,
                    kind: kind.to_string(),
                    mime_type: mime_type.to_string(),
                    size,
                    content: String::new(),
                    truncated: false,
                    error: Some(format!("Read error: {e}")),
                };
            }
        }
        Err(e) => {
            return FilePreview {
                path: cleaned.to_string(),
                name,
                kind: kind.to_string(),
                mime_type: mime_type.to_string(),
                size,
                content: String::new(),
                truncated: false,
                error: Some(format!("Open error: {e}")),
            };
        }
    }

    let truncated = buf.len() > MAX_PREVIEW_BYTES;
    if truncated {
        buf.truncate(MAX_PREVIEW_BYTES);
    }

    let is_binary = buf.iter().take(4096).any(|&b| b == 0);
    if is_binary {
        return FilePreview {
            path: cleaned.to_string(),
            name,
            kind: "FILE".to_string(),
            mime_type: "application/octet-stream".to_string(),
            size,
            content: String::new(),
            truncated: false,
            error: Some("Binary file preview is not supported".to_string()),
        };
    }

    FilePreview {
        path: cleaned.to_string(),
        name,
        kind: kind.to_string(),
        mime_type: mime_type.to_string(),
        size,
        content: String::from_utf8_lossy(&buf).to_string(),
        truncated,
        error: None,
    }
}

pub fn uploads_total_bytes(paths: &DaemonPaths) -> u64 {
    let mut total = 0u64;
    for dir in [paths.uploads_dir(), paths.uploads_dir().join(".model")] {
        if let Ok(rd) = fs::read_dir(dir) {
            for entry in rd.flatten() {
                if let Ok(meta) = entry.metadata() {
                    if meta.is_file() {
                        total = total.saturating_add(meta.len());
                    }
                }
            }
        }
    }
    total
}

pub fn clear_uploads(paths: &DaemonPaths) -> std::io::Result<usize> {
    let mut removed = 0usize;
    for dir in [paths.uploads_dir(), paths.uploads_dir().join(".model")] {
        if let Ok(rd) = fs::read_dir(dir) {
            for entry in rd.flatten() {
                if entry.path().is_file() && fs::remove_file(entry.path()).is_ok() {
                    removed += 1;
                }
            }
        }
    }
    Ok(removed)
}

pub fn load_memories(paths: &DaemonPaths) -> MemoryState {
    fs::read_to_string(paths.memories_file())
        .ok()
        .and_then(|s| serde_json::from_str(&s).ok())
        .unwrap_or_default()
}

pub fn save_and_sync_memories(paths: &DaemonPaths, state: &MemoryState) -> std::io::Result<()> {
    let raw = serde_json::to_string_pretty(state).unwrap_or_else(|_| "{}".to_string());
    atomic_write(&paths.memories_file(), raw.as_bytes(), 0o644)?;

    let block = if state.enabled && !state.items.is_empty() {
        let mut lines = vec![
            MEMORY_START.to_string(),
            "# Persistent User Memories".to_string(),
        ];
        for item in &state.items {
            lines.push(format!("- {}", item.text.trim()));
        }
        lines.push(MEMORY_END.to_string());
        Some(lines.join("\n"))
    } else {
        None
    };

    let targets = [
        paths.home_dir.join("AGENTS.md"),
        paths.user_config_dir().join("MEMORY.md"),
    ];
    for target in targets {
        let _ = sync_memory_block(&target, block.as_deref());
    }
    Ok(())
}

fn sync_memory_block(file: &Path, block: Option<&str>) -> std::io::Result<()> {
    let existing = fs::read_to_string(file).unwrap_or_default();
    let cleaned = strip_memory_block(&existing);
    let next = match block {
        Some(b) if cleaned.trim().is_empty() => format!("{b}\n"),
        Some(b) => format!("{}\n\n{b}\n", cleaned.trim_end()),
        None => {
            if cleaned.trim().is_empty() {
                String::new()
            } else {
                format!("{}\n", cleaned.trim_end())
            }
        }
    };
    if next.is_empty() && !file.exists() {
        return Ok(());
    }
    atomic_write(file, next.as_bytes(), 0o644)
}

fn strip_memory_block(input: &str) -> String {
    if let (Some(start), Some(end)) = (input.find(MEMORY_START), input.find(MEMORY_END)) {
        if end >= start {
            let mut out = String::with_capacity(input.len());
            out.push_str(&input[..start]);
            out.push_str(&input[end + MEMORY_END.len()..]);
            return out.trim().to_string();
        }
    }
    input.trim().to_string()
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn memory_sync_preserves_user_content() {
        let dir = std::env::temp_dir().join(format!("sevensins-mem-{}", uuid::Uuid::new_v4()));
        let paths = DaemonPaths::for_test(&dir);
        paths.ensure_dirs().unwrap();
        let agents_md = paths.home_dir.join("AGENTS.md");
        atomic_write(&agents_md, b"# Custom Rule\nAlways use Rust.\n", 0o644).unwrap();

        let state = MemoryState {
            enabled: true,
            items: vec![MemoryItem {
                id: "1".to_string(),
                text: "Prefer casual Indonesian".to_string(),
                created_at: 1,
            }],
        };
        save_and_sync_memories(&paths, &state).unwrap();
        let text = fs::read_to_string(&agents_md).unwrap();
        assert!(text.contains("# Custom Rule"));
        assert!(text.contains("Prefer casual Indonesian"));

        save_and_sync_memories(&paths, &MemoryState { enabled: false, items: state.items }).unwrap();
        let cleared = fs::read_to_string(&agents_md).unwrap();
        assert!(cleared.contains("# Custom Rule"));
        assert!(!cleared.contains("Prefer casual Indonesian"));

        let _ = fs::remove_dir_all(dir);
    }

    #[test]
    fn fs_crud_respects_permissions_and_protects_system_paths() {
        let root = std::env::temp_dir().join(format!("sevensins-fs-{}", uuid::Uuid::new_v4()));
        fs::create_dir_all(&root).unwrap();
        let root_str = root.to_string_lossy().to_string();

        // mkdir + duplicate rejection
        let sub = create_directory(&root_str, "demo").unwrap();
        assert!(Path::new(&sub).is_dir());
        assert!(create_directory(&root_str, "demo").is_err());
        assert!(create_directory(&root_str, "../escape").is_err());

        // touch + edit preserves executable mode
        let script = create_file(&sub, "run.sh", "#!/bin/sh\necho hi\n").unwrap();
        fs::set_permissions(&script, fs::Permissions::from_mode(0o755)).unwrap();
        write_text_file(&script, "#!/bin/sh\necho updated\n").unwrap();
        assert_eq!(fs::read_to_string(&script).unwrap(), "#!/bin/sh\necho updated\n");
        assert_eq!(fs::metadata(&script).unwrap().permissions().mode() & 0o777, 0o755);

        // rename + collision check
        let renamed = rename_fs_entry(&script, "launch.sh").unwrap();
        assert!(!Path::new(&script).exists());
        assert!(Path::new(&renamed).is_file());

        // protected paths refused
        assert!(delete_fs_entry("/").is_err());
        assert!(delete_fs_entry("/etc").is_err());
        assert!(delete_fs_entry("/root/workspace").is_err());
        assert!(rename_fs_entry("/root", "other").is_err());

        // delete file and recursive dir
        delete_fs_entry(&renamed).unwrap();
        assert!(!Path::new(&renamed).exists());
        delete_fs_entry(&sub).unwrap();
        assert!(!Path::new(&sub).exists());

        let _ = fs::remove_dir_all(root);
    }

    #[test]
    fn search_workspace_files_ignores_build_dirs_and_ranks_matches() {
        let dir = std::env::temp_dir().join(format!("sevensins-search-{}", uuid::Uuid::new_v4()));
        let paths = DaemonPaths::for_test(&dir);
        fs::create_dir_all(dir.join("src")).unwrap();
        fs::create_dir_all(dir.join("target/debug")).unwrap();
        fs::write(dir.join("src/pty.rs"), "pub fn ok() {}").unwrap();
        fs::write(dir.join("src/api_pty.rs"), "").unwrap();
        fs::write(dir.join("target/debug/pty.rs"), "").unwrap();

        let root_str = dir.to_string_lossy().to_string();
        let hits = search_workspace_files(&paths, Some(&root_str), "pty", 10);
        let rels: Vec<&str> = hits.iter().map(|h| h.rel.as_str()).collect();
        assert_eq!(rels, vec!["src/pty.rs", "src/api_pty.rs"]);

        let top = search_workspace_files(&paths, Some(&root_str), "", 10);
        assert!(top.iter().any(|h| h.rel == "src" && h.is_dir));
        assert!(!top.iter().any(|h| h.rel == "target"));

        let _ = fs::remove_dir_all(dir);
    }
}
