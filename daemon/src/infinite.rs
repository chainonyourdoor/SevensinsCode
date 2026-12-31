use crate::config::{atomic_write, DaemonPaths};
use crate::providers::{ApiMode, CustomProvider};
use crate::routes::ToolJobState;
use flate2::read::GzDecoder;
use futures_util::StreamExt;
use reqwest::{Client, Method};
use serde::{Deserialize, Serialize};
use serde_json::{json, Value};
use sha2::{Digest, Sha256};
use std::collections::{BTreeMap, HashMap};
use std::fs::{self, File};
use std::io::{Read, Write};
use std::os::unix::fs::PermissionsExt;
use std::path::{Component, Path, PathBuf};
use std::process::Stdio;
use std::sync::{Arc, Mutex};
use std::time::Duration;
use tar::Archive;
use tokio::process::Command;
use zip::ZipArchive;

pub const INFINITE_PROVIDER_ID: &str = "opencode-infinite";
pub const INFINITE_PROVIDER_NAME: &str = "OpenCode Infinite";
pub const INFINITE_ZEN_BASE_URL: &str = "https://opencode.ai/zen/v1";

const GITLAB_PROJECT_ID: &str = "88367491";
const UPDATE_MANIFEST_URL: &str =
    "https://gitlab.com/jekooo/opencode-infinite/-/raw/main/plugin-update.json";
const RELEASES_API_URL: &str =
    "https://gitlab.com/api/v4/projects/88367491/releases?per_page=20";
const RAW_BASE_URL: &str = "https://gitlab.com/jekooo/opencode-infinite/-/raw";
const PACKAGE_BASE_URL: &str =
    "https://gitlab.com/api/v4/projects/88367491/packages/generic/opencode-infinite-plugin";

const WIREPROXY_VERSION: &str = "1.1.3";
const WIREPROXY_SHA_ARM64: &str =
    "370e00bd2167960d1ecd1c3c1439715bbaa94a0a110a2040468670c9af6021b6";
const WIREPROXY_SHA_X64: &str =
    "e88c1d090740373fc606c1bafd81d9a5eadc642cce5667616e20e9d7a444f51c";

const BUNDLED_SIDECAR_PATHS: &[&str] = &[
    "/usr/local/lib/sevensinscode/infinite-sidecar",
    "/usr/local/lib/sevensins/infinite-sidecar",
];

const FALLBACK_FREE_MODELS: &[&str] = &[
    "big-pickle",
    "mimo-v2.6-flash-free",
    "deepseek-v4.1-flash-free",
    "nemotron-3.5-super-vl-free",
    "nemotron-3.5-lightning-free",
    "hy4-flash-free",
    "iceman-free",
    "jev-1.13-free",
    "muse-ember-1.1-free",
    "flint-v1.1-free",
    "crux-alpha-free",
];

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
pub struct InfiniteCache {
    #[serde(default)]
    pub latest_version: Option<String>,
    #[serde(default)]
    pub free_models: Vec<String>,
}

pub fn load_infinite_cache(paths: &DaemonPaths) -> InfiniteCache {
    fs::read_to_string(paths.infinite_cache_file())
        .ok()
        .and_then(|s| serde_json::from_str(&s).ok())
        .unwrap_or_default()
}

pub fn save_infinite_cache(paths: &DaemonPaths, cache: &InfiniteCache) {
    let _ = paths.ensure_dirs();
    if let Ok(json) = serde_json::to_string_pretty(cache) {
        let _ = atomic_write(&paths.infinite_cache_file(), json.as_bytes(), 0o600);
    }
}

fn linux_arch_tag() -> &'static str {
    match std::env::consts::ARCH {
        "x86_64" => "x64",
        _ => "arm64",
    }
}

pub fn sidecar_bin_dir(paths: &DaemonPaths) -> PathBuf {
    paths.opencode_infinite_plugin_dir().join("sidecar/bin")
}

pub fn sidecar_binary(paths: &DaemonPaths) -> PathBuf {
    sidecar_bin_dir(paths).join("infinite-sidecar")
}

pub fn wireproxy_binary(paths: &DaemonPaths) -> PathBuf {
    sidecar_bin_dir(paths).join(format!("wireproxy-linux-{}", linux_arch_tag()))
}

pub fn tor_binary(paths: &DaemonPaths) -> PathBuf {
    sidecar_bin_dir(paths).join("tor")
}

pub fn bundled_sidecar_path(paths: &DaemonPaths) -> Option<PathBuf> {
    for p in BUNDLED_SIDECAR_PATHS {
        let pb = PathBuf::from(p);
        if pb.is_file() {
            return Some(pb);
        }
    }
    let in_bin = paths.bin_dir.join("infinite-sidecar");
    if in_bin.is_file() {
        return Some(in_bin);
    }
    None
}

pub fn detect_installed_version(paths: &DaemonPaths) -> Option<String> {
    let pkg_path = paths.opencode_infinite_plugin_dir().join("package.json");
    if !pkg_path.is_file() || !sidecar_binary(paths).is_file() {
        return None;
    }
    let raw = fs::read_to_string(&pkg_path).ok()?;
    let val: Value = serde_json::from_str(&raw).ok()?;
    val.get("version")
        .and_then(Value::as_str)
        .map(|s| s.trim().to_string())
        .filter(|s| !s.is_empty())
}

pub fn is_installed(paths: &DaemonPaths) -> bool {
    detect_installed_version(paths).is_some()
}

pub fn is_update_available(installed: Option<&str>, latest: Option<&str>) -> bool {
    let (Some(inst), Some(lat)) = (installed, latest) else {
        return false;
    };
    let parse = |s: &str| -> Vec<u64> {
        s.trim()
            .trim_start_matches('v')
            .split(|c: char| !c.is_ascii_digit())
            .filter(|p| !p.is_empty())
            .filter_map(|p| p.parse::<u64>().ok())
            .collect()
    };
    let a = parse(inst);
    let b = parse(lat);
    if a.is_empty() || b.is_empty() {
        return inst.trim() != lat.trim();
    }
    let len = a.len().max(b.len());
    for i in 0..len {
        let av = *a.get(i).unwrap_or(&0);
        let bv = *b.get(i).unwrap_or(&0);
        if bv > av {
            return true;
        }
        if bv < av {
            return false;
        }
    }
    false
}

pub fn build_virtual_provider(paths: &DaemonPaths) -> Option<CustomProvider> {
    if !is_installed(paths) {
        return None;
    }
    let cache = load_infinite_cache(paths);
    let models = if !cache.free_models.is_empty() {
        cache.free_models
    } else {
        FALLBACK_FREE_MODELS.iter().map(|s| (*s).to_string()).collect()
    };
    let default_model = models
        .first()
        .cloned()
        .unwrap_or_else(|| "big-pickle".to_string());
    let mut headers = BTreeMap::new();
    headers.insert("User-Agent".to_string(), "opencode/1.0".to_string());
    headers.insert("x-opencode-client".to_string(), "cli".to_string());

    Some(CustomProvider {
        id: INFINITE_PROVIDER_ID.to_string(),
        name: INFINITE_PROVIDER_NAME.to_string(),
        api_mode: ApiMode::OpenaiCompatible,
        base_url: INFINITE_ZEN_BASE_URL.to_string(),
        headers,
        disabled_headers: Vec::new(),
        api_key: "public".to_string(),
        extra_api_keys: Vec::new(),
        models,
        default_model,
        enabled: true,
    })
}

pub async fn fetch_and_cache_free_models(paths: &DaemonPaths, http: &Client) -> Vec<String> {
    let url = format!("{INFINITE_ZEN_BASE_URL}/models");
    let resp = http
        .get(&url)
        .header("User-Agent", "opencode/1.0")
        .header("Authorization", "Bearer public")
        .timeout(Duration::from_secs(12))
        .send()
        .await;

    let mut found = Vec::new();
    if let Ok(r) = resp {
        if r.status().is_success() {
            if let Ok(val) = r.json::<Value>().await {
                if let Some(arr) = val.get("data").and_then(Value::as_array) {
                    for item in arr {
                        let id = item
                            .get("id")
                            .and_then(Value::as_str)
                            .unwrap_or("")
                            .trim();
                        if id.is_empty() {
                            continue;
                        }
                        let lower = id.to_ascii_lowercase();
                        if lower == "big-pickle" || lower.ends_with("-free") || lower.contains("free") {
                            if !found.iter().any(|x| x == id) {
                                found.push(id.to_string());
                            }
                        }
                    }
                }
            }
        }
    }

    if !found.is_empty() {
        let mut cache = load_infinite_cache(paths);
        cache.free_models = found.clone();
        save_infinite_cache(paths, &cache);
        return found;
    }

    let cache = load_infinite_cache(paths);
    if !cache.free_models.is_empty() {
        cache.free_models
    } else {
        FALLBACK_FREE_MODELS.iter().map(|s| (*s).to_string()).collect()
    }
}

pub async fn fetch_latest_version(paths: &DaemonPaths, http: &Client) -> Option<String> {
    let mut latest = None;
    if let Ok(resp) = http
        .get(UPDATE_MANIFEST_URL)
        .header("User-Agent", "sevensinscoded")
        .timeout(Duration::from_secs(12))
        .send()
        .await
    {
        if resp.status().is_success() {
            if let Ok(val) = resp.json::<Value>().await {
                if let Some(v) = val.get("version").and_then(Value::as_str) {
                    let t = v.trim();
                    if !t.is_empty() {
                        latest = Some(t.to_string());
                    }
                }
            }
        }
    }

    if latest.is_none() {
        if let Ok(resp) = http
            .get(RELEASES_API_URL)
            .header("User-Agent", "sevensinscoded")
            .timeout(Duration::from_secs(12))
            .send()
            .await
        {
            if resp.status().is_success() {
                if let Ok(list) = resp.json::<Vec<Value>>().await {
                    for item in list {
                        if let Some(tag) = item.get("tag_name").and_then(Value::as_str) {
                            if let Some(ver) = tag.strip_prefix("plugin-v") {
                                let t = ver.trim();
                                if !t.is_empty() {
                                    latest = Some(t.to_string());
                                    break;
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if let Some(ref ver) = latest {
        let mut cache = load_infinite_cache(paths);
        cache.latest_version = Some(ver.clone());
        save_infinite_cache(paths, &cache);
    }
    latest
}

pub fn control_base_url() -> String {
    let port = std::env::var("INFINITE_CONTROL_PORT")
        .ok()
        .and_then(|s| s.trim().parse::<u16>().ok())
        .filter(|&p| p > 0)
        .unwrap_or(18130);
    format!("http://127.0.0.1:{port}")
}

pub fn gate_proxy_url() -> String {
    let port = std::env::var("INFINITE_GATE_PORT")
        .ok()
        .and_then(|s| s.trim().parse::<u16>().ok())
        .filter(|&p| p > 0)
        .unwrap_or(18120);
    format!("http://127.0.0.1:{port}")
}

pub fn build_proxied_http_client(proxy_url: &str) -> Result<Client, String> {
    let proxy = reqwest::Proxy::all(proxy_url)
        .map_err(|e| format!("Invalid Infinite gate proxy URL {proxy_url}: {e}"))?;
    Client::builder()
        .proxy(proxy)
        .user_agent("opencode/1.0")
        .http1_only()
        .tcp_keepalive(Some(Duration::from_secs(20)))
        .connect_timeout(Duration::from_secs(30))
        .build()
        .map_err(|e| format!("Failed building proxied HTTP client: {e}"))
}

fn read_control_token(paths: &DaemonPaths) -> Option<String> {
    let tok_path = paths.opencode_infinite_state_dir().join("control.token");
    fs::read_to_string(tok_path)
        .ok()
        .map(|s| s.trim().to_string())
        .filter(|s| !s.is_empty())
}

pub async fn sidecar_request(
    paths: &DaemonPaths,
    http: &Client,
    method: Method,
    path_and_query: &str,
    body: Option<Value>,
    timeout_secs: u64,
) -> Result<Value, String> {
    let token = read_control_token(paths)
        .ok_or_else(|| "infinite-sidecar control token not found (engine stopped)".to_string())?;
    let url = format!("{}{}", control_base_url(), path_and_query);
    let mut req = http
        .request(method, &url)
        .header("Authorization", format!("Bearer {token}"))
        .timeout(Duration::from_secs(timeout_secs));
    if let Some(b) = body {
        req = req.json(&b);
    }
    let resp = req
        .send()
        .await
        .map_err(|e| format!("infinite-sidecar unreachable: {e}"))?;
    let status = resp.status();
    let text = resp
        .text()
        .await
        .map_err(|e| format!("Failed reading sidecar response: {e}"))?;
    let parsed: Value = serde_json::from_str(&text)
        .unwrap_or_else(|_| json!({ "ok": status.is_success(), "message": text.trim() }));
    if !status.is_success() && parsed.get("ok").and_then(Value::as_bool) != Some(false) {
        let msg = parsed
            .get("message")
            .or_else(|| parsed.get("error"))
            .and_then(Value::as_str)
            .unwrap_or("Sidecar request failed");
        return Err(format!("{msg} (HTTP {})", status.as_u16()));
    }
    Ok(parsed)
}

pub async fn sidecar_status_if_alive(paths: &DaemonPaths, http: &Client) -> Option<Value> {
    let val = sidecar_request(paths, http, Method::GET, "/status", None, 2)
        .await
        .ok()?;
    if val.get("controlProtocol").and_then(Value::as_u64) == Some(2) {
        Some(val)
    } else {
        None
    }
}

#[cfg(unix)]
fn libc_kill(pid: i32, sig: i32) {
    unsafe {
        let _ = libc::kill(pid, sig);
    }
}

#[cfg(not(unix))]
fn libc_kill(_pid: i32, _sig: i32) {}

async fn reap_stale_sidecar_and_helpers(paths: &DaemonPaths) {
    let state_dir = paths.opencode_infinite_state_dir();
    let tor_marker = state_dir.join("tor/torrc").to_string_lossy().to_string();
    let bin_marker = sidecar_binary(paths).to_string_lossy().to_string();
    let my_pid = std::process::id() as i32;

    if let Ok(proc_dir) = fs::read_dir("/proc") {
        let mut pids_to_kill = Vec::new();
        for entry in proc_dir.flatten() {
            let Ok(pid) = entry.file_name().to_string_lossy().parse::<i32>() else {
                continue;
            };
            if pid <= 1 || pid == my_pid {
                continue;
            }
            let cmdline = fs::read(entry.path().join("cmdline"))
                .map(|b| String::from_utf8_lossy(&b).replace('\0', " "))
                .unwrap_or_default();
            if cmdline.contains(&bin_marker) || cmdline.contains(&tor_marker) {
                pids_to_kill.push(pid);
            }
        }
        if !pids_to_kill.is_empty() {
            for &pid in &pids_to_kill {
                libc_kill(pid, 15);
            }
            tokio::time::sleep(Duration::from_millis(500)).await;
            for &pid in &pids_to_kill {
                if Path::new(&format!("/proc/{pid}")).exists() {
                    libc_kill(pid, 9);
                }
            }
        }
    }
}

pub async fn ensure_sidecar_running(paths: &DaemonPaths, http: &Client) -> Result<Value, String> {
    if let Some(status) = sidecar_status_if_alive(paths, http).await {
        return Ok(status);
    }

    let bin = sidecar_binary(paths);
    if !bin.is_file() {
        return Err("OpenCode Infinite is not installed yet".to_string());
    }
    reap_stale_sidecar_and_helpers(paths).await;
    let state_dir = paths.opencode_infinite_state_dir();
    fs::create_dir_all(&state_dir).map_err(|e| format!("Failed creating state dir: {e}"))?;
    let log_file = fs::OpenOptions::new()
        .create(true)
        .append(true)
        .open(state_dir.join("sidecar.log"))
        .map_err(|e| format!("Failed opening sidecar.log: {e}"))?;
    let log_err = log_file
        .try_clone()
        .map_err(|e| format!("Failed cloning log handle: {e}"))?;

    let bin_dir = sidecar_bin_dir(paths);
    let existing_path = std::env::var("PATH")
        .unwrap_or_else(|_| "/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin".to_string());
    let path_env = format!("{}:{existing_path}", bin_dir.display());

    let mut cmd = std::process::Command::new(&bin);
    cmd.env("HOME", &paths.home_dir)
        .env("PATH", &path_env)
        .env("INFINITE_STATE_DIR", &state_dir)
        .stdin(Stdio::null())
        .stdout(Stdio::from(log_file))
        .stderr(Stdio::from(log_err));

    #[cfg(unix)]
    {
        use std::os::unix::process::CommandExt;
        unsafe {
            cmd.pre_exec(|| {
                let _ = libc::setsid();
                Ok(())
            });
        }
    }

    let _child = cmd
        .spawn()
        .map_err(|e| format!("Failed spawning infinite-sidecar: {e}"))?;

    for _ in 0..24 {
        tokio::time::sleep(Duration::from_millis(250)).await;
        if let Some(status) = sidecar_status_if_alive(paths, http).await {
            return Ok(status);
        }
    }

    Err("infinite-sidecar started but did not respond on 127.0.0.1:18130 in time".to_string())
}

pub async fn stop_sidecar(paths: &DaemonPaths, http: &Client) -> Result<Value, String> {
    let res = if sidecar_status_if_alive(paths, http).await.is_some() {
        let r = sidecar_request(paths, http, Method::POST, "/stop", Some(json!({})), 4).await;
        tokio::time::sleep(Duration::from_millis(400)).await;
        r
    } else {
        Ok(json!({ "ok": true, "message": "Sidecar stopped" }))
    };
    reap_stale_sidecar_and_helpers(paths).await;
    match res {
        Ok(v) => Ok(v),
        Err(_) => Ok(json!({ "ok": true, "message": "Sidecar stopped" })),
    }
}

pub async fn build_overview(
    paths: &DaemonPaths,
    http: &Client,
    check_updates: bool,
    jobs: &Arc<Mutex<HashMap<String, ToolJobState>>>,
) -> Value {
    let installed_version = detect_installed_version(paths);
    let installed = installed_version.is_some();
    let latest_version = if check_updates {
        fetch_latest_version(paths, http).await
    } else {
        load_infinite_cache(paths).latest_version
    };
    let update_available = is_update_available(
        installed_version.as_deref(),
        latest_version.as_deref(),
    );
    let status = if installed {
        sidecar_status_if_alive(paths, http).await
    } else {
        None
    };
    let sidecar_running = status.is_some();

    let (tokens, history) = if sidecar_running {
        let (t, h) = tokio::join!(
            sidecar_request(paths, http, Method::GET, "/tokens", None, 4),
            sidecar_request(paths, http, Method::GET, "/history", None, 4),
        );
        (t.ok(), h.ok())
    } else {
        (None, None)
    };

    let cache = load_infinite_cache(paths);
    let models = if !cache.free_models.is_empty() {
        cache.free_models
    } else if installed {
        FALLBACK_FREE_MODELS.iter().map(|s| (*s).to_string()).collect()
    } else {
        Vec::new()
    };

    let job = jobs
        .lock()
        .ok()
        .and_then(|g| g.get(INFINITE_PROVIDER_ID).cloned());

    json!({
        "installed": installed,
        "installed_version": installed_version,
        "latest_version": latest_version,
        "update_available": update_available,
        "sidecar_running": sidecar_running,
        "wireproxy_installed": wireproxy_binary(paths).is_file(),
        "tor_installed": tor_binary(paths).is_file(),
        "gate_url": gate_proxy_url(),
        "models": models,
        "status": status,
        "tokens": tokens,
        "history": history.and_then(|v| v.get("history").cloned()).unwrap_or_else(|| json!([])),
        "job": job,
        "gitlab_project_id": GITLAB_PROJECT_ID,
    })
}

// ---------------------------------------------------------------------------
// Install / Update / Uninstall with ToolJobState progress tracking
// ---------------------------------------------------------------------------

fn update_job(
    jobs: &Arc<Mutex<HashMap<String, ToolJobState>>>,
    action: &str,
    status: &str,
    phase: &str,
    progress: f32,
    log_line: Option<&str>,
    error: Option<String>,
) {
    if let Ok(mut map) = jobs.lock() {
        let entry = map
            .entry(INFINITE_PROVIDER_ID.to_string())
            .or_insert_with(|| ToolJobState {
                tool_id: INFINITE_PROVIDER_ID.to_string(),
                action: action.to_string(),
                status: status.to_string(),
                phase: phase.to_string(),
                progress,
                log: String::new(),
                error: None,
            });
        entry.action = action.to_string();
        entry.status = status.to_string();
        entry.phase = phase.to_string();
        entry.progress = progress;
        if let Some(line) = log_line {
            if !entry.log.is_empty() {
                entry.log.push('\n');
            }
            entry.log.push_str(line);
            if entry.log.len() > 8000 {
                let tail = entry.log.split_off(entry.log.len() - 6000);
                entry.log = tail;
            }
        }
        entry.error = error;
    }
}

fn sha256_file_hex(path: &Path) -> Result<String, String> {
    let mut f = File::open(path).map_err(|e| format!("Failed opening {}: {e}", path.display()))?;
    let mut hasher = Sha256::new();
    let mut buf = [0u8; 64 * 1024];
    loop {
        let n = f.read(&mut buf).map_err(|e| format!("Read failed: {e}"))?;
        if n == 0 {
            break;
        }
        hasher.update(&buf[..n]);
    }
    let digest = hasher.finalize();
    Ok(digest.iter().map(|b| format!("{b:02x}")).collect())
}

fn parse_sha256sums_entry(sums_text: &str, filename: &str) -> Option<String> {
    for line in sums_text.lines() {
        let trimmed = line.trim();
        if trimmed.is_empty() || trimmed.starts_with('#') {
            continue;
        }
        let mut parts = trimmed.split_whitespace();
        let hash = parts.next()?;
        let name = parts.next()?.trim_start_matches('*');
        if hash.len() == 64
            && hash.chars().all(|c| c.is_ascii_hexdigit())
            && name == filename
        {
            return Some(hash.to_ascii_lowercase());
        }
    }
    None
}

async fn download_to_file(
    http: &Client,
    url: &str,
    dest: &Path,
    jobs: &Arc<Mutex<HashMap<String, ToolJobState>>>,
    action: &str,
    start_prog: f32,
    span_prog: f32,
    label: &str,
) -> Result<(), String> {
    if let Some(parent) = dest.parent() {
        fs::create_dir_all(parent).map_err(|e| e.to_string())?;
    }
    update_job(jobs, action, "running", label, start_prog, Some(label), None);

    let resp = http
        .get(url)
        .header("User-Agent", "sevensinscoded")
        .timeout(Duration::from_secs(180))
        .send()
        .await
        .map_err(|e| format!("Download failed ({url}): {e}"))?;
    if !resp.status().is_success() {
        return Err(format!("HTTP {} downloading {url}", resp.status()));
    }
    let total = resp.content_length().unwrap_or(0);
    let mut stream = resp.bytes_stream();
    let mut file = File::create(dest).map_err(|e| format!("Failed creating {}: {e}", dest.display()))?;
    let mut downloaded: u64 = 0;
    let mut last_bucket = 0u64;

    while let Some(item) = stream.next().await {
        let chunk = item.map_err(|e| format!("Stream download failed: {e}"))?;
        file.write_all(&chunk).map_err(|e| format!("Write failed: {e}"))?;
        downloaded += chunk.len() as u64;
        if total > 0 {
            let pct = (downloaded * 20) / total;
            if pct > last_bucket {
                last_bucket = pct;
                let frac = (downloaded as f32 / total as f32).clamp(0.0, 1.0);
                update_job(
                    jobs,
                    action,
                    "running",
                    &format!("{label} ({:.0}%)", frac * 100.0),
                    start_prog + span_prog * frac,
                    None,
                    None,
                );
            }
        }
    }
    file.flush().map_err(|e| e.to_string())?;
    Ok(())
}

fn extract_release_zip(zip_path: &Path, dest_dir: &Path) -> Result<(), String> {
    let file = File::open(zip_path).map_err(|e| format!("Failed opening archive: {e}"))?;
    let mut archive = ZipArchive::new(file).map_err(|e| format!("Invalid plugin zip: {e}"))?;
    fs::create_dir_all(dest_dir).map_err(|e| format!("Failed creating install dir: {e}"))?;

    for i in 0..archive.len() {
        let mut entry = archive.by_index(i).map_err(|e| e.to_string())?;
        let raw_name = entry
            .name()
            .map_err(|e| format!("Invalid ZIP entry name: {e}"))?
            .replace('\\', "/");
        if raw_name.is_empty() || raw_name.starts_with('/') {
            continue;
        }
        let rel = Path::new(&raw_name);
        if rel
            .components()
            .any(|c| matches!(c, Component::ParentDir | Component::RootDir | Component::Prefix(_)))
        {
            return Err(format!("Refusing unsafe zip entry path: {raw_name}"));
        }
        let top = rel
            .components()
            .next()
            .and_then(|c| c.as_os_str().to_str())
            .unwrap_or("");
        if top != "plugin" && top != "agents" {
            continue;
        }
        if raw_name.ends_with(".exe") || raw_name.ends_with(".dll") {
            continue;
        }

        let out_path = dest_dir.join(rel);
        if entry.is_dir() || raw_name.ends_with('/') {
            fs::create_dir_all(&out_path).map_err(|e| e.to_string())?;
            continue;
        }
        if let Some(parent) = out_path.parent() {
            fs::create_dir_all(parent).map_err(|e| e.to_string())?;
        }
        let mut out = File::create(&out_path).map_err(|e| e.to_string())?;
        std::io::copy(&mut entry, &mut out).map_err(|e| e.to_string())?;
        if raw_name.ends_with(".sh") {
            let _ = fs::set_permissions(&out_path, fs::Permissions::from_mode(0o755));
        }
    }
    Ok(())
}

fn copy_executable_atomic(src: &Path, dest: &Path) -> Result<(), String> {
    if let Some(parent) = dest.parent() {
        fs::create_dir_all(parent).map_err(|e| e.to_string())?;
    }
    let tmp = dest.with_file_name(format!(
        ".{}.tmp.{}",
        dest.file_name().and_then(|n| n.to_str()).unwrap_or("bin"),
        uuid::Uuid::new_v4()
    ));
    fs::copy(src, &tmp).map_err(|e| format!("Failed staging {}: {e}", dest.display()))?;
    fs::set_permissions(&tmp, fs::Permissions::from_mode(0o755))
        .map_err(|e| format!("chmod failed: {e}"))?;
    fs::rename(&tmp, dest).map_err(|e| format!("rename failed: {e}"))?;
    Ok(())
}

fn extract_binary_from_tgz(tgz_path: &Path, bin_name: &str, dest: &Path) -> Result<bool, String> {
    let f = File::open(tgz_path).map_err(|e| e.to_string())?;
    let gz = GzDecoder::new(f);
    let mut tar = Archive::new(gz);
    for entry in tar.entries().map_err(|e| e.to_string())? {
        let mut entry = entry.map_err(|e| e.to_string())?;
        let p = entry.path().map_err(|e| e.to_string())?;
        if p.file_name().and_then(|n| n.to_str()) == Some(bin_name) {
            if let Some(parent) = dest.parent() {
                fs::create_dir_all(parent).map_err(|e| e.to_string())?;
            }
            let tmp = dest.with_file_name(format!(".{bin_name}.tmp.{}", uuid::Uuid::new_v4()));
            {
                let mut out = File::create(&tmp).map_err(|e| e.to_string())?;
                std::io::copy(&mut entry, &mut out).map_err(|e| e.to_string())?;
            }
            fs::set_permissions(&tmp, fs::Permissions::from_mode(0o755))
                .map_err(|e| e.to_string())?;
            fs::rename(&tmp, dest).map_err(|e| e.to_string())?;
            return Ok(true);
        }
    }
    Ok(false)
}

async fn stage_wireproxy(
    paths: &DaemonPaths,
    http: &Client,
    tmp_dir: &Path,
    jobs: &Arc<Mutex<HashMap<String, ToolJobState>>>,
    action: &str,
) -> Result<(), String> {
    let target = wireproxy_binary(paths);
    if target.is_file() {
        let _ = fs::set_permissions(&target, fs::Permissions::from_mode(0o755));
        return Ok(());
    }
    for cand in [
        PathBuf::from("/usr/local/bin/wireproxy"),
        PathBuf::from("/usr/bin/wireproxy"),
    ] {
        if cand.is_file() {
            copy_executable_atomic(&cand, &target)?;
            return Ok(());
        }
    }
    let arch = linux_arch_tag();
    let (gh_arch, want_sha) = if arch == "x64" {
        ("amd64", WIREPROXY_SHA_X64)
    } else {
        ("arm64", WIREPROXY_SHA_ARM64)
    };
    let asset = format!("wireproxy_linux_{gh_arch}.tar.gz");
    let url = format!(
        "https://github.com/windtf/wireproxy/releases/download/v{WIREPROXY_VERSION}/{asset}"
    );
    let archive = tmp_dir.join(&asset);
    download_to_file(
        http,
        &url,
        &archive,
        jobs,
        action,
        0.58,
        0.16,
        "Downloading wireproxy (WARP)...",
    )
    .await?;

    let have_sha = sha256_file_hex(&archive)?;
    if have_sha != want_sha {
        let _ = fs::remove_file(&archive);
        return Err(format!("wireproxy checksum mismatch: {have_sha}"));
    }
    let ok = extract_binary_from_tgz(&archive, "wireproxy", &target)?;
    let _ = fs::remove_file(&archive);
    if !ok {
        return Err("wireproxy binary not found in archive".to_string());
    }
    Ok(())
}

async fn stage_tor(
    paths: &DaemonPaths,
    jobs: &Arc<Mutex<HashMap<String, ToolJobState>>>,
    action: &str,
) {
    let target = tor_binary(paths);
    if target.is_file() {
        let _ = fs::set_permissions(&target, fs::Permissions::from_mode(0o755));
        return;
    }
    let find_sys = || {
        [
            PathBuf::from("/usr/sbin/tor"),
            PathBuf::from("/usr/bin/tor"),
            PathBuf::from("/usr/local/bin/tor"),
        ]
        .into_iter()
        .find(|p| p.is_file())
    };
    if let Some(sys) = find_sys() {
        let _ = copy_executable_atomic(&sys, &target);
        return;
    }
    update_job(jobs, action, "running", "Installing tor package...", 0.78, Some("apt-get install -y tor"), None);
    let _ = Command::new("sh")
        .args(["-c", "DEBIAN_FRONTEND=noninteractive apt-get update -qq && apt-get install -y --no-install-recommends tor"])
        .stdout(Stdio::null())
        .stderr(Stdio::null())
        .status()
        .await;
    if let Some(sys) = find_sys() {
        let _ = copy_executable_atomic(&sys, &target);
    }
}

async fn stage_sidecar(
    paths: &DaemonPaths,
    jobs: &Arc<Mutex<HashMap<String, ToolJobState>>>,
    action: &str,
) -> Result<(), String> {
    let target = sidecar_binary(paths);
    if let Some(bundled) = bundled_sidecar_path(paths) {
        update_job(jobs, action, "running", "Staging bundled infinite-sidecar...", 0.50, Some("Using bundled infinite-sidecar binary"), None);
        copy_executable_atomic(&bundled, &target)?;
        return Ok(());
    }

    let cargo_bin = [
        PathBuf::from("/root/.cargo/bin/cargo"),
        PathBuf::from("/usr/local/cargo/bin/cargo"),
        PathBuf::from("/usr/bin/cargo"),
    ]
    .into_iter()
    .find(|p| p.is_file());

    if let Some(cargo) = cargo_bin {
        let sidecar_src = paths.opencode_infinite_plugin_dir().join("sidecar");
        let manifest = sidecar_src.join("Cargo.toml");
        if manifest.is_file() {
            update_job(jobs, action, "running", "Building infinite-sidecar from source...", 0.48, Some("Running cargo build --release for infinite-sidecar..."), None);
            let out = Command::new(cargo)
                .args([
                    "build",
                    "--release",
                    "--manifest-path",
                    &manifest.to_string_lossy(),
                ])
                .output()
                .await
                .map_err(|e| format!("Failed invoking cargo: {e}"))?;
            if !out.status.success() {
                let err_tail = String::from_utf8_lossy(&out.stderr);
                return Err(format!(
                    "cargo build infinite-sidecar failed: {}",
                    err_tail.chars().rev().take(400).collect::<String>().chars().rev().collect::<String>()
                ));
            }
            let built = sidecar_src.join("target/release/infinite-sidecar");
            if built.is_file() {
                copy_executable_atomic(&built, &target)?;
                return Ok(());
            }
        }
    }

    if target.is_file() {
        let _ = fs::set_permissions(&target, fs::Permissions::from_mode(0o755));
        return Ok(());
    }

    Err("infinite-sidecar binary not found and Rust cargo is unavailable to build it. Install Rust/cargo in Linux Tools first.".to_string())
}

pub async fn install_or_update(
    paths: &DaemonPaths,
    http: &Client,
    jobs: &Arc<Mutex<HashMap<String, ToolJobState>>>,
    action: &str,
) -> Result<String, String> {
    let tmp_dir = std::env::temp_dir().join(format!("sevensinscode-inf-{}", uuid::Uuid::new_v4()));
    let _ = fs::create_dir_all(&tmp_dir);

    update_job(jobs, action, "running", "Resolving latest release...", 0.05, Some("Checking GitLab release manifest..."), None);
    let version = fetch_latest_version(paths, http)
        .await
        .ok_or_else(|| "Failed to resolve latest OpenCode Infinite release from GitLab".to_string())?;
    let tag = format!("plugin-v{version}");
    let zip_name = format!("opencode-infinite-plugin-{version}.zip");
    let zip_url = format!("{PACKAGE_BASE_URL}/{version}/{zip_name}");
    let sums_url = format!("{RAW_BASE_URL}/{tag}/SHA256SUMS");

    let zip_path = tmp_dir.join(&zip_name);
    download_to_file(
        http,
        &zip_url,
        &zip_path,
        jobs,
        action,
        0.10,
        0.26,
        &format!("Downloading OpenCode Infinite v{version}"),
    )
    .await?;

    update_job(jobs, action, "running", "Verifying SHA-256 checksum...", 0.38, Some("Verifying release SHA256SUMS..."), None);
    let sums_resp = http
        .get(&sums_url)
        .header("User-Agent", "sevensinscoded")
        .timeout(Duration::from_secs(20))
        .send()
        .await
        .map_err(|e| format!("Failed fetching SHA256SUMS: {e}"))?;
    if !sums_resp.status().is_success() {
        let _ = fs::remove_dir_all(&tmp_dir);
        return Err(format!("SHA256SUMS HTTP {}", sums_resp.status()));
    }
    let sums_text = sums_resp.text().await.map_err(|e| e.to_string())?;
    let want_sha = parse_sha256sums_entry(&sums_text, &zip_name)
        .ok_or_else(|| format!("No checksum for {zip_name}"))?;
    let have_sha = sha256_file_hex(&zip_path)?;
    if have_sha != want_sha {
        let _ = fs::remove_dir_all(&tmp_dir);
        return Err(format!("Checksum mismatch for {zip_name}"));
    }

    let _ = stop_sidecar(paths, http).await;

    update_job(jobs, action, "running", "Extracting plugin files...", 0.44, Some("Unpacking release archive..."), None);
    let install_root = paths.opencode_infinite_root();
    extract_release_zip(&zip_path, &install_root)?;

    stage_sidecar(paths, jobs, action).await?;
    stage_wireproxy(paths, http, &tmp_dir, jobs, action).await?;
    stage_tor(paths, jobs, action).await;
    let _ = fs::remove_dir_all(&tmp_dir);

    update_job(jobs, action, "running", "Fetching OpenCode free models...", 0.86, Some("Querying OpenCode Zen free model catalog..."), None);
    let models = fetch_and_cache_free_models(paths, http).await;

    update_job(jobs, action, "running", "Starting infinite-sidecar...", 0.93, Some(&format!("Starting sidecar ({} models ready)...", models.len())), None);
    let _ = ensure_sidecar_running(paths, http).await;

    update_job(jobs, action, "done", &format!("OpenCode Infinite v{version} ready"), 1.0, Some(&format!("Installed v{version} successfully")), None);
    Ok(version)
}

pub async fn uninstall(
    paths: &DaemonPaths,
    http: &Client,
    jobs: &Arc<Mutex<HashMap<String, ToolJobState>>>,
) -> Result<(), String> {
    update_job(jobs, "uninstall", "running", "Stopping infinite-sidecar...", 0.25, Some("Stopping sidecar & helpers..."), None);
    let _ = stop_sidecar(paths, http).await;

    update_job(jobs, "uninstall", "running", "Removing plugin files...", 0.70, Some("Deleting plugin directory..."), None);
    let root = paths.opencode_infinite_root();
    if root.exists() {
        fs::remove_dir_all(&root).map_err(|e| format!("Failed removing {}: {e}", root.display()))?;
    }
    let mut cache = load_infinite_cache(paths);
    cache.free_models.clear();
    save_infinite_cache(paths, &cache);

    update_job(jobs, "uninstall", "done", "OpenCode Infinite removed", 1.0, Some("Uninstalled cleanly"), None);
    Ok(())
}
