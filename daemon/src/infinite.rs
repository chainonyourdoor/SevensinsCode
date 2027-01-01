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

pub fn opencode_config_dir(paths: &DaemonPaths) -> PathBuf {
    paths.home_dir.join(".config/opencode")
}

pub fn find_opencode_binary(paths: &DaemonPaths) -> Option<PathBuf> {
    let candidates = [
        PathBuf::from("/usr/local/bin/opencode"),
        paths.home_dir.join(".opencode/bin/opencode"),
        paths.home_dir.join(".local/bin/opencode"),
        PathBuf::from("/usr/bin/opencode"),
    ];
    candidates.into_iter().find(|p| p.is_file())
}

pub fn register_opencode_plugin(paths: &DaemonPaths) {
    let cfg_dir = opencode_config_dir(paths);
    let _ = fs::create_dir_all(&cfg_dir);
    let cfg_path = cfg_dir.join("opencode.json");
    let mut root: Value = fs::read_to_string(&cfg_path)
        .ok()
        .and_then(|s| serde_json::from_str(&s).ok())
        .filter(|v: &Value| v.is_object())
        .unwrap_or_else(|| json!({ "$schema": "https://opencode.ai/config.json" }));

    let target = paths
        .opencode_infinite_plugin_dir()
        .to_string_lossy()
        .trim_end_matches('/')
        .to_string();

    if let Some(obj) = root.as_object_mut() {
        let mut kept: Vec<Value> = Vec::new();
        for key in ["plugins", "plugin"] {
            if let Some(arr) = obj.get(key).and_then(Value::as_array) {
                for item in arr {
                    let s = item.as_str().unwrap_or("");
                    if !s.to_ascii_lowercase().contains("opencode-infinite-plugin")
                        && !kept.contains(item)
                    {
                        kept.push(item.clone());
                    }
                }
            }
        }
        obj.remove("plugin");
        kept.push(Value::String(target));
        obj.insert("plugins".to_string(), Value::Array(kept));
    }
    if let Ok(formatted) = serde_json::to_string_pretty(&root) {
        let _ = atomic_write(&cfg_path, formatted.as_bytes(), 0o600);
    }
}

async fn install_opencode_from_github(
    paths: &DaemonPaths,
    http: &Client,
) -> Result<PathBuf, String> {
    let want_arch = match std::env::consts::ARCH {
        "x86_64" => "x64",
        _ => "arm64",
    };
    let resp = http
        .get("https://api.github.com/repos/anomalyco/opencode/releases/latest")
        .header("User-Agent", "SevensinsCode")
        .header("Accept", "application/vnd.github+json")
        .timeout(Duration::from_secs(20))
        .send()
        .await
        .map_err(|e| format!("GitHub opencode release check failed: {e}"))?;
    if !resp.status().is_success() {
        return Err(format!("GitHub opencode API HTTP {}", resp.status()));
    }
    let val: Value = resp.json().await.map_err(|e| e.to_string())?;
    let url = val
        .get("assets")
        .and_then(Value::as_array)
        .and_then(|arr| {
            arr.iter().find_map(|a| {
                let name = a.get("name").and_then(Value::as_str).unwrap_or("");
                let low = name.to_ascii_lowercase();
                if low.contains("linux")
                    && (low.contains(want_arch) || (want_arch == "arm64" && low.contains("aarch64")))
                    && !low.contains("musl")
                    && low.ends_with(".tar.gz")
                {
                    a.get("browser_download_url")
                        .and_then(Value::as_str)
                        .map(|s| s.to_string())
                } else {
                    None
                }
            })
        })
        .ok_or_else(|| "No compatible Linux opencode .tar.gz release asset found".to_string())?;

    let tmp_dir = paths.data_dir.join("tmp");
    let _ = fs::create_dir_all(&tmp_dir);
    let archive = tmp_dir.join(format!("opencode-{}.tar.gz", uuid::Uuid::new_v4()));
    let bytes = http
        .get(&url)
        .header("User-Agent", "SevensinsCode")
        .timeout(Duration::from_secs(120))
        .send()
        .await
        .map_err(|e| format!("Failed downloading opencode archive: {e}"))?
        .error_for_status()
        .map_err(|e| format!("OpenCode archive HTTP error: {e}"))?
        .bytes()
        .await
        .map_err(|e| format!("Failed reading opencode archive: {e}"))?;
    fs::write(&archive, &bytes).map_err(|e| e.to_string())?;

    let dest = paths.bin_dir.join("opencode");
    let ok = extract_binary_from_tgz(&archive, "opencode", &dest)?;
    let _ = fs::remove_file(&archive);
    if !ok {
        return Err("opencode binary not found inside release archive".to_string());
    }
    Ok(dest)
}

async fn install_opencode_binary_core(paths: &DaemonPaths, http: &Client) -> Result<PathBuf, String> {
    if let Some(bin) = find_opencode_binary(paths) {
        return Ok(bin);
    }
    // 1) Official bash installer (must run with bash, NOT POSIX sh/dash!)
    let out = Command::new("bash")
        .args([
            "-c",
            "curl -fsSL https://opencode.ai/v2/install | bash -s -- --no-modify-path",
        ])
        .env("HOME", &paths.home_dir)
        .env("PATH", "/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin")
        .stdin(Stdio::null())
        .output()
        .await;
    if let Ok(o) = out {
        if o.status.success() {
            if let Some(bin) = find_opencode_binary(paths) {
                let target = paths.bin_dir.join("opencode");
                if bin != target && !target.is_file() {
                    let _ = copy_executable_atomic(&bin, &target);
                }
                return Ok(find_opencode_binary(paths).unwrap_or(bin));
            }
        }
    }
    // 2) Fallback: direct GitHub release binary extraction
    install_opencode_from_github(paths, http).await
}

async fn ensure_opencode_binary(
    paths: &DaemonPaths,
    http: &Client,
    jobs: &Arc<Mutex<HashMap<String, ToolJobState>>>,
    action: &str,
) -> Result<PathBuf, String> {
    if let Some(bin) = find_opencode_binary(paths) {
        return Ok(bin);
    }
    update_job(
        jobs,
        action,
        "running",
        "Installing OpenCode runtime...",
        0.82,
        Some("Installing OpenCode binary (required for free models)..."),
        None,
    );
    install_opencode_binary_core(paths, http).await
}

/// Ensures infinite-sidecar is running, auto-rotate options are ON, and mode is AUTO (WARP/Tor/Proxy).
pub async fn ensure_auto_ready(paths: &DaemonPaths, http: &Client) -> Result<Value, String> {
    let status = ensure_sidecar_running(paths, http).await?;
    let opts = status.get("options");
    let auto_on = opts.and_then(|o| o.get("auto")).and_then(Value::as_bool).unwrap_or(false);
    let rotate_forever = opts
        .and_then(|o| o.get("rotateForever"))
        .and_then(Value::as_bool)
        .unwrap_or(false);
    if !auto_on || !rotate_forever {
        let _ = sidecar_request(
            paths,
            http,
            Method::POST,
            "/options",
            Some(json!({
                "auto": true,
                "rotateForever": true,
                "autoResumeGoal": true
            })),
            15,
        )
        .await;
    }

    let mode = status
        .get("mode")
        .and_then(Value::as_str)
        .unwrap_or("")
        .to_ascii_uppercase();
    let active = status
        .get("active")
        .and_then(Value::as_str)
        .unwrap_or("")
        .trim();
    let ip = status
        .get("ip")
        .and_then(Value::as_str)
        .unwrap_or("")
        .trim();
    let stopped = status
        .get("stopped")
        .and_then(Value::as_bool)
        .unwrap_or(false);
    if mode.is_empty() || mode == "NONE" || active.is_empty() || ip.is_empty() || stopped {
        let _ = sidecar_request(
            paths,
            http,
            Method::POST,
            "/mode",
            Some(json!({ "mode": "AUTO" })),
            60,
        )
        .await;
    }
    Ok(sidecar_status_if_alive(paths, http).await.unwrap_or(status))
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct MappedInfiniteSession {
    pub external_id: String,
    #[serde(default)]
    pub last_synced_msg_count: usize,
}

#[derive(Debug, Clone, Deserialize)]
#[serde(untagged)]
enum StoredInfiniteSession {
    Legacy(String),
    Full(MappedInfiniteSession),
}

fn infinite_sessions_file(paths: &DaemonPaths) -> PathBuf {
    paths.data_dir.join("infinite_sessions.json")
}

fn read_infinite_session_map(paths: &DaemonPaths) -> HashMap<String, MappedInfiniteSession> {
    let Ok(raw) = fs::read_to_string(infinite_sessions_file(paths)) else {
        return HashMap::new();
    };
    let Ok(raw_map) = serde_json::from_str::<HashMap<String, StoredInfiniteSession>>(&raw) else {
        return HashMap::new();
    };
    raw_map
        .into_iter()
        .filter_map(|(k, v)| match v {
            StoredInfiniteSession::Legacy(id) if !id.trim().is_empty() => Some((
                k,
                MappedInfiniteSession {
                    external_id: id,
                    last_synced_msg_count: 0,
                },
            )),
            StoredInfiniteSession::Full(entry) if !entry.external_id.trim().is_empty() => {
                Some((k, entry))
            }
            _ => None,
        })
        .collect()
}

pub fn load_mapped_infinite_session(
    paths: &DaemonPaths,
    local_sid: &str,
) -> Option<MappedInfiniteSession> {
    read_infinite_session_map(paths).remove(local_sid)
}

pub fn update_mapped_infinite_sync_count(paths: &DaemonPaths, local_sid: &str, count: usize) {
    let mut map = read_infinite_session_map(paths);
    if let Some(entry) = map.get_mut(local_sid) {
        entry.last_synced_msg_count = count;
        if let Ok(json) = serde_json::to_string_pretty(&map) {
            let _ = atomic_write(&infinite_sessions_file(paths), json.as_bytes(), 0o600);
        }
    }
}

fn load_mapped_opencode_session(paths: &DaemonPaths, local_sid: &str) -> Option<String> {
    load_mapped_infinite_session(paths, local_sid).map(|e| e.external_id)
}

fn save_mapped_opencode_session(paths: &DaemonPaths, local_sid: &str, oc_sid: &str) {
    let _ = paths.ensure_dirs();
    let mut map = read_infinite_session_map(paths);
    let prev = map.get(local_sid).map(|e| e.last_synced_msg_count).unwrap_or(0);
    map.insert(
        local_sid.to_string(),
        MappedInfiniteSession {
            external_id: oc_sid.to_string(),
            last_synced_msg_count: prev,
        },
    );
    if let Ok(json) = serde_json::to_string_pretty(&map) {
        let _ = atomic_write(&infinite_sessions_file(paths), json.as_bytes(), 0o600);
    }
}

pub fn forget_mapped_opencode_session(paths: &DaemonPaths, local_sid: &str) {
    let mut map = read_infinite_session_map(paths);
    if map.remove(local_sid).is_some() {
        if let Ok(json) = serde_json::to_string_pretty(&map) {
            let _ = atomic_write(&infinite_sessions_file(paths), json.as_bytes(), 0o600);
        }
    }
}

#[derive(Debug, Clone, Default)]
pub struct InfiniteTurnOutcome {
    pub text: String,
    pub thought: String,
    pub input_tokens: u64,
    pub output_tokens: u64,
    pub cache_read_tokens: u64,
    pub duration_ms: u64,
    pub first_token_ms: u64,
}

#[derive(Debug, Clone)]
pub enum InfiniteStreamChunk {
    Thought(String),
    Text(String),
    Tool {
        id: String,
        name: String,
        title: String,
        status: String,
        raw_input: String,
        raw_output: String,
    },
}

/// Runs a turn on OpenCode Infinite's free models via the local OpenCode client routed
/// through `infinite-sidecar`'s rotating gate (`127.0.0.1:18120`), with live streaming and
/// automatic exit-IP rotation on free-limit errors.
pub async fn run_infinite_turn<F>(
    paths: &DaemonPaths,
    http: &Client,
    local_session_id: &str,
    cwd: &Path,
    model_id: &str,
    thinking_level: &str,
    prompt_text: &str,
    attachment_paths: &[String],
    auto_approve: bool,
    mut cancel_rx: tokio::sync::watch::Receiver<bool>,
    mut on_chunk: F,
) -> Result<InfiniteTurnOutcome, String>
where
    F: FnMut(InfiniteStreamChunk) + Send,
{
    let bin = match find_opencode_binary(paths) {
        Some(b) => b,
        None => install_opencode_binary_core(paths, http).await.map_err(|e| {
            format!("OpenCode runtime not found and auto-install failed: {e}")
        })?,
    };
    register_opencode_plugin(paths);
    ensure_auto_ready(paths, http)
        .await
        .map_err(|e| format!("OpenCode Infinite proxy not ready: {e}"))?;

    let clean_model = model_id
        .trim()
        .strip_prefix("opencode-infinite/")
        .or_else(|| model_id.trim().strip_prefix("opencode/"))
        .unwrap_or(model_id.trim());
    let model_arg = format!("opencode/{clean_model}");
    let _ = thinking_level; // thinking flag enabled below

    let gate = gate_proxy_url();
    let max_attempts = 8usize;
    let mut last_err = String::new();
    let mut route_limit_hits = 0usize;
    let mut active_route = sidecar_status_if_alive(paths, http)
        .await
        .and_then(|s| {
            s.get("active")
                .or_else(|| s.get("mode"))
                .and_then(Value::as_str)
                .map(|v| v.to_ascii_uppercase())
        })
        .unwrap_or_else(|| "WARP".to_string());
    let warp_reg_blocked = sidecar_status_if_alive(paths, http)
        .await
        .and_then(|s| s.get("message").and_then(Value::as_str).map(|m| m.to_ascii_lowercase()))
        .is_some_and(|m| m.contains("refusing new warp") || m.contains("warp registration"));
    if warp_reg_blocked && active_route == "WARP" {
        route_limit_hits = 1; // escalate straight to TOR/PROXY on first limit hit
    }

    for attempt in 0..max_attempts {
        if *cancel_rx.borrow() {
            return Err("Cancelled".to_string());
        }
        let started = std::time::Instant::now();
        let mut first_token_ms: Option<u64> = None;
        let mut outcome = InfiniteTurnOutcome::default();
        let mut emitted_text = false;
        let mut hit_free_limit = false;
        let mut hit_transport_err = false;

        let mut cmd = Command::new(&bin);
        cmd.arg("run")
            .arg("--format")
            .arg("json")
            .arg("--thinking")
            .arg("-m")
            .arg(&model_arg);

        if auto_approve {
            cmd.arg("--auto");
        }
        if let Some(oc_sid) = load_mapped_opencode_session(paths, local_session_id) {
            cmd.arg("-s").arg(oc_sid);
        }
        for att in attachment_paths {
            if Path::new(att).is_file() {
                cmd.arg("-f").arg(att);
            }
        }
        cmd.arg("--").arg(prompt_text);

        if cwd.is_dir() {
            cmd.current_dir(cwd);
        }
        cmd.env("HOME", &paths.home_dir)
            .env("HTTP_PROXY", &gate)
            .env("HTTPS_PROXY", &gate)
            .env("ALL_PROXY", &gate)
            .env("http_proxy", &gate)
            .env("https_proxy", &gate)
            .env("all_proxy", &gate)
            .env("NO_PROXY", "127.0.0.1,localhost,::1")
            .env("no_proxy", "127.0.0.1,localhost,::1")
            .env("OPENCODE_DISABLE_CHANNEL_DB", "1")
            .env("OPENCODE_INFINITE_FREE_RETRY", "0")
            .stdin(Stdio::null())
            .stdout(Stdio::piped())
            .stderr(Stdio::piped());

        let mut child = cmd
            .spawn()
            .map_err(|e| format!("Failed launching OpenCode Infinite runtime: {e}"))?;

        let stdout = child.stdout.take().ok_or("Missing stdout pipe")?;
        let stderr = child.stderr.take();
        let stderr_task = tokio::spawn(async move {
            use tokio::io::AsyncReadExt;
            let mut buf = String::new();
            if let Some(mut err_pipe) = stderr {
                let _ = err_pipe.read_to_string(&mut buf).await;
            }
            buf
        });

        use tokio::io::{AsyncBufReadExt, BufReader};
        let mut lines = BufReader::new(stdout).lines();

        loop {
            let next_line = tokio::select! {
                biased;
                _ = cancel_rx.changed() => {
                    if *cancel_rx.borrow() {
                        let _ = child.kill().await;
                        return Err("Cancelled".to_string());
                    }
                    continue;
                }
                line = lines.next_line() => line,
            };

            match next_line {
                Ok(Some(raw)) => {
                    let trimmed = raw.trim();
                    if trimmed.is_empty() {
                        continue;
                    }
                    let Ok(val) = serde_json::from_str::<Value>(trimmed) else {
                        if trimmed.to_ascii_lowercase().contains("freeusagelimit")
                            || trimmed.to_ascii_lowercase().contains("free usage limit")
                        {
                            hit_free_limit = true;
                        }
                        continue;
                    };

                    if let Some(oc_sid) = val.get("sessionID").and_then(Value::as_str) {
                        if oc_sid.starts_with("ses_") {
                            save_mapped_opencode_session(paths, local_session_id, oc_sid);
                        }
                    }

                    let evt_type = val.get("type").and_then(Value::as_str).unwrap_or("");
                    match evt_type {
                        "reasoning" => {
                            if let Some(t) = val
                                .get("part")
                                .and_then(|p| p.get("text"))
                                .and_then(Value::as_str)
                            {
                                if !t.is_empty() {
                                    if first_token_ms.is_none() {
                                        first_token_ms = Some(started.elapsed().as_millis() as u64);
                                    }
                                    if !outcome.thought.is_empty() {
                                        outcome.thought.push_str("\n\n");
                                        on_chunk(InfiniteStreamChunk::Thought("\n\n".to_string()));
                                    }
                                    outcome.thought.push_str(t);
                                    on_chunk(InfiniteStreamChunk::Thought(t.to_string()));
                                }
                            }
                        }
                        "text" => {
                            if let Some(t) = val
                                .get("part")
                                .and_then(|p| p.get("text"))
                                .and_then(Value::as_str)
                            {
                                if !t.is_empty() {
                                    if first_token_ms.is_none() {
                                        first_token_ms = Some(started.elapsed().as_millis() as u64);
                                    }
                                    emitted_text = true;
                                    if !outcome.text.is_empty() {
                                        outcome.text.push('\n');
                                        on_chunk(InfiniteStreamChunk::Text("\n".to_string()));
                                    }
                                    outcome.text.push_str(t);
                                    on_chunk(InfiniteStreamChunk::Text(t.to_string()));
                                }
                            }
                        }
                        "tool_use" => {
                            if let Some(part) = val.get("part") {
                                let id = part
                                    .get("id")
                                    .or_else(|| part.get("partID"))
                                    .and_then(Value::as_str)
                                    .unwrap_or("tool")
                                    .to_string();
                                let tool_name = part
                                    .get("tool")
                                    .and_then(Value::as_str)
                                    .unwrap_or("tool")
                                    .to_string();
                                let state = part.get("state");
                                let status = state
                                    .and_then(|s| s.get("status"))
                                    .and_then(Value::as_str)
                                    .unwrap_or("completed")
                                    .to_string();
                                let title = state
                                    .and_then(|s| s.get("title"))
                                    .and_then(Value::as_str)
                                    .unwrap_or(&tool_name)
                                    .to_string();
                                let raw_in = state
                                    .and_then(|s| s.get("input"))
                                    .map(|v| serde_json::to_string_pretty(v).unwrap_or_default())
                                    .unwrap_or_default();
                                let raw_out = state
                                    .and_then(|s| s.get("output"))
                                    .and_then(Value::as_str)
                                    .unwrap_or("")
                                    .to_string();
                                on_chunk(InfiniteStreamChunk::Tool {
                                    id,
                                    name: tool_name,
                                    title,
                                    status,
                                    raw_input: raw_in,
                                    raw_output: raw_out,
                                });
                            }
                        }
                        "step_finish" => {
                            if let Some(toks) = val.get("part").and_then(|p| p.get("tokens")) {
                                outcome.input_tokens = outcome
                                    .input_tokens
                                    .saturating_add(toks.get("input").and_then(Value::as_u64).unwrap_or(0));
                                outcome.output_tokens = outcome
                                    .output_tokens
                                    .saturating_add(toks.get("output").and_then(Value::as_u64).unwrap_or(0));
                                outcome.cache_read_tokens = outcome.cache_read_tokens.saturating_add(
                                    toks.get("cache")
                                        .and_then(|c| c.get("read"))
                                        .and_then(Value::as_u64)
                                        .unwrap_or(0),
                                );
                            }
                        }
                        "error" => {
                            let err_type = val
                                .get("error")
                                .and_then(|e| e.get("type"))
                                .and_then(Value::as_str)
                                .unwrap_or("")
                                .to_ascii_lowercase();
                            let msg = val
                                .get("error")
                                .and_then(|e| e.get("message").or(Some(e)))
                                .and_then(Value::as_str)
                                .or_else(|| val.get("message").and_then(Value::as_str))
                                .unwrap_or("OpenCode Infinite error");
                            let low = msg.to_ascii_lowercase();
                            if err_type.contains("free-limit")
                                || err_type.contains("quota")
                                || low.contains("free usage limit")
                                || low.contains("quotaexceeded")
                                || low.contains("free-limit")
                                || low.contains("rate limit")
                                || low.contains("429")
                            {
                                hit_free_limit = true;
                            }
                            if err_type.contains("transport")
                                || low.contains("econnrefused")
                                || low.contains("econnreset")
                                || low.contains("unable to connect")
                                || low.contains("socket connection was closed")
                            {
                                hit_transport_err = true;
                            }
                            last_err = msg.to_string();
                        }
                        _ => {}
                    }
                }
                Ok(None) => break,
                Err(e) => {
                    last_err = format!("Stream read error: {e}");
                    break;
                }
            }
        }

        let status = child.wait().await.ok();
        let stderr_text = stderr_task.await.unwrap_or_default();
        let stderr_low = stderr_text.to_ascii_lowercase();
        if stderr_low.contains("free usage limit")
            || stderr_low.contains("freeusagelimit")
            || stderr_low.contains("free-limit")
        {
            hit_free_limit = true;
        }
        if stderr_low.contains("econnrefused")
            || stderr_low.contains("econnreset")
            || stderr_low.contains("unable to connect")
        {
            hit_transport_err = true;
        }

        let ok_exit = status.is_some_and(|s| s.success());
        if (ok_exit || emitted_text) && !hit_free_limit && !hit_transport_err {
            outcome.duration_ms = started.elapsed().as_millis() as u64;
            outcome.first_token_ms = first_token_ms.unwrap_or(outcome.duration_ms);
            return Ok(outcome);
        }

        if (hit_free_limit || hit_transport_err) && !emitted_text && attempt + 1 < max_attempts {
            if hit_transport_err {
                let _ = ensure_auto_ready(paths, http).await;
            }
            route_limit_hits += 1;
            // Escalate across routes when a route is burned (e.g., WARP's 4 shared Cloudflare IPs)
            let next_route = if route_limit_hits >= 2 {
                match active_route.as_str() {
                    "WARP" | "AUTO" | "NONE" => Some("TOR"),
                    "TOR" => Some("PROXY"),
                    _ => None,
                }
            } else {
                None
            };
            if let Some(target_mode) = next_route {
                route_limit_hits = 0;
                active_route = target_mode.to_string();
                let switch_res = sidecar_request(
                    paths,
                    http,
                    Method::POST,
                    "/mode",
                    Some(json!({ "mode": target_mode })),
                    60,
                )
                .await;
                let switched_ok = switch_res
                    .as_ref()
                    .ok()
                    .and_then(|v| v.get("ok").and_then(Value::as_bool))
                    .unwrap_or(false);
                if !switched_ok && target_mode == "TOR" {
                    active_route = "PROXY".to_string();
                    let _ = sidecar_request(
                        paths,
                        http,
                        Method::POST,
                        "/mode",
                        Some(json!({ "mode": "PROXY" })),
                        60,
                    )
                    .await;
                }
            } else {
                let _ = sidecar_request(
                    paths,
                    http,
                    Method::POST,
                    "/new-ip",
                    Some(json!({})),
                    60,
                )
                .await;
            }
            continue;
        }

        if last_err.is_empty() {
            let clean_err = stderr_text.trim();
            last_err = if clean_err.is_empty() {
                "OpenCode Infinite request failed (no output)".to_string()
            } else {
                clean_err.chars().take(360).collect()
            };
        }
        return Err(last_err);
    }

    Err(if last_err.is_empty() {
        "OpenCode Infinite failed after rotating exit IPs".to_string()
    } else {
        last_err
    })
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

fn read_control_tokens(paths: &DaemonPaths) -> Vec<String> {
    let candidates = [
        paths.opencode_infinite_state_dir().join("control.token"),
        paths.home_dir.join(".config/opencode-infinite-plugin/control.token"),
        paths.home_dir.join(".local/state/opencode-infinite/control.token"),
    ];
    let mut out = Vec::new();
    for p in candidates {
        if let Ok(raw) = fs::read_to_string(&p) {
            let tok = raw.trim().to_string();
            if !tok.is_empty() && !out.contains(&tok) {
                out.push(tok);
            }
        }
    }
    out
}

pub async fn sidecar_request(
    paths: &DaemonPaths,
    http: &Client,
    method: Method,
    path_and_query: &str,
    body: Option<Value>,
    timeout_secs: u64,
) -> Result<Value, String> {
    let tokens = read_control_tokens(paths);
    if tokens.is_empty() {
        return Err("infinite-sidecar control token not found (engine stopped)".to_string());
    }
    let url = format!("{}{}", control_base_url(), path_and_query);
    let mut last_status = reqwest::StatusCode::UNAUTHORIZED;
    let mut last_parsed = json!({ "ok": false, "message": "control token required" });

    for token in tokens {
        let mut req = http
            .request(method.clone(), &url)
            .header("Authorization", format!("Bearer {token}"))
            .timeout(Duration::from_secs(timeout_secs));
        if let Some(ref b) = body {
            req = req.json(b);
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
        if status == reqwest::StatusCode::UNAUTHORIZED {
            last_status = status;
            last_parsed = parsed;
            continue;
        }
        if !status.is_success() && parsed.get("ok").and_then(Value::as_bool) != Some(false) {
            let msg = parsed
                .get("message")
                .or_else(|| parsed.get("error"))
                .and_then(Value::as_str)
                .unwrap_or("Sidecar request failed");
            return Err(format!("{msg} (HTTP {})", status.as_u16()));
        }
        return Ok(parsed);
    }

    let msg = last_parsed
        .get("message")
        .and_then(Value::as_str)
        .unwrap_or("Unauthorized control token");
    Err(format!("{msg} (HTTP {})", last_status.as_u16()))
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
    pkg_lock: &Arc<tokio::sync::Mutex<()>>,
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
    let _guard = pkg_lock.lock().await;
    let _ = Command::new("sh")
        .args(["-c", "DEBIAN_FRONTEND=noninteractive apt-get -o DPkg::Lock::Timeout=120 update -qq && DEBIAN_FRONTEND=noninteractive apt-get -o DPkg::Lock::Timeout=120 install -y --no-install-recommends tor"])
        .stdout(Stdio::null())
        .stderr(Stdio::null())
        .status()
        .await;
    if let Some(sys) = find_sys() {
        let _ = copy_executable_atomic(&sys, &target);
    }
}

async fn cargo_supports_edition2024(cargo: &Path) -> bool {
    let Ok(out) = Command::new(cargo).arg("--version").output().await else {
        return false;
    };
    if !out.status.success() {
        return false;
    }
    let s = String::from_utf8_lossy(&out.stdout);
    // e.g. "cargo 1.85.0 (..." -> require major > 1 || (major == 1 && minor >= 85)
    let Some(ver) = s.split_whitespace().nth(1) else {
        return false;
    };
    let mut parts = ver.split('.');
    let major = parts.next().and_then(|p| p.parse::<u32>().ok()).unwrap_or(0);
    let minor = parts.next().and_then(|p| p.parse::<u32>().ok()).unwrap_or(0);
    major > 1 || (major == 1 && minor >= 85)
}

async fn find_or_install_modern_cargo(
    paths: &DaemonPaths,
    jobs: &Arc<Mutex<HashMap<String, ToolJobState>>>,
    action: &str,
) -> Option<PathBuf> {
    let candidates = [
        paths.home_dir.join(".cargo/bin/cargo"),
        PathBuf::from("/root/.cargo/bin/cargo"),
        PathBuf::from("/usr/local/cargo/bin/cargo"),
        PathBuf::from("/usr/bin/cargo"),
    ];
    for c in &candidates {
        if c.is_file() && cargo_supports_edition2024(c).await {
            return Some(c.clone());
        }
    }
    update_job(
        jobs,
        action,
        "running",
        "Installing modern Rust toolchain (rustup)...",
        0.46,
        Some("System cargo is missing or older than 1.85 (edition2024 required); installing stable rustup..."),
        None,
    );
    let status = Command::new("sh")
        .args(["-c", "curl --proto '=https' --tlsv1.2 -sSf https://sh.rustup.rs | sh -s -- -y --profile minimal --default-toolchain stable"])
        .env("HOME", &paths.home_dir)
        .stdout(Stdio::null())
        .stderr(Stdio::null())
        .status()
        .await;
    if status.map(|s| s.success()).unwrap_or(false) {
        let rustup_cargo = paths.home_dir.join(".cargo/bin/cargo");
        if rustup_cargo.is_file() {
            return Some(rustup_cargo);
        }
    }
    None
}

fn bundled_sidecar_version(bundled: &Path) -> Option<String> {
    let ver_file = bundled.with_extension("version");
    fs::read_to_string(ver_file)
        .ok()
        .map(|s| s.trim().to_string())
        .filter(|s| !s.is_empty())
}

async fn stage_sidecar(
    paths: &DaemonPaths,
    jobs: &Arc<Mutex<HashMap<String, ToolJobState>>>,
    action: &str,
    target_version: &str,
) -> Result<(), String> {
    let target = sidecar_binary(paths);
    let bundled = bundled_sidecar_path(paths);
    if let Some(ref bpath) = bundled {
        let bver = bundled_sidecar_version(bpath);
        let bundled_is_fresh = match bver.as_deref() {
            Some(v) => !is_update_available(Some(v), Some(target_version)),
            None => action != "update",
        };
        if bundled_is_fresh {
            update_job(
                jobs,
                action,
                "running",
                "Staging bundled infinite-sidecar...",
                0.50,
                Some("Using up-to-date bundled infinite-sidecar binary"),
                None,
            );
            copy_executable_atomic(bpath, &target)?;
            return Ok(());
        }
    }

    let cargo_bin = find_or_install_modern_cargo(paths, jobs, action).await;

    if let Some(cargo) = cargo_bin {
        let sidecar_src = paths.opencode_infinite_plugin_dir().join("sidecar");
        let manifest = sidecar_src.join("Cargo.toml");
        if manifest.is_file() {
            update_job(jobs, action, "running", "Building infinite-sidecar from source...", 0.50, Some("Running cargo build --release for infinite-sidecar..."), None);
            let cargo_dir = cargo.parent().map(|p| p.to_string_lossy().to_string()).unwrap_or_default();
            let base_path = std::env::var("PATH").unwrap_or_else(|_| "/usr/local/bin:/usr/bin:/bin".to_string());
            let merged_path = if cargo_dir.is_empty() { base_path } else { format!("{cargo_dir}:{base_path}") };
            let out = Command::new(&cargo)
                .args([
                    "build",
                    "--release",
                    "--manifest-path",
                    &manifest.to_string_lossy(),
                ])
                .env("HOME", &paths.home_dir)
                .env("PATH", merged_path)
                .output()
                .await
                .map_err(|e| format!("Failed invoking cargo: {e}"))?;
            if out.status.success() {
                let built = sidecar_src.join("target/release/infinite-sidecar");
                if built.is_file() {
                    copy_executable_atomic(&built, &target)?;
                    return Ok(());
                }
            } else if bundled.is_none() {
                let err_tail = String::from_utf8_lossy(&out.stderr);
                return Err(format!(
                    "cargo build infinite-sidecar failed: {}",
                    err_tail.chars().rev().take(400).collect::<String>().chars().rev().collect::<String>()
                ));
            }
        }
    }

    if let Some(bpath) = bundled {
        update_job(
            jobs,
            action,
            "running",
            "Staging bundled infinite-sidecar...",
            0.55,
            Some("Using bundled infinite-sidecar binary"),
            None,
        );
        copy_executable_atomic(&bpath, &target)?;
        return Ok(());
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
    pkg_lock: &Arc<tokio::sync::Mutex<()>>,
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

    stage_sidecar(paths, jobs, action, &version).await?;
    stage_wireproxy(paths, http, &tmp_dir, jobs, action).await?;
    stage_tor(paths, jobs, pkg_lock, action).await;
    let _ = fs::remove_dir_all(&tmp_dir);

    ensure_opencode_binary(paths, http, jobs, action).await?;
    register_opencode_plugin(paths);

    update_job(jobs, action, "running", "Fetching OpenCode free models...", 0.86, Some("Querying OpenCode Zen free model catalog..."), None);
    let models = fetch_and_cache_free_models(paths, http).await;

    update_job(jobs, action, "running", "Starting infinite-sidecar (AUTO mode)...", 0.93, Some(&format!("Starting sidecar in AUTO mode ({} models ready)...", models.len())), None);
    let _ = ensure_auto_ready(paths, http).await;

    update_job(jobs, action, "done", &format!("OpenCode Infinite v{version} ready"), 1.0, Some(&format!("Installed v{version} (AUTO mode ready)")), None);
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
