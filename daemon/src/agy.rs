use crate::config::{atomic_write, DaemonPaths};
use crate::infinite::is_update_available;
use crate::providers::{ApiMode, CustomProvider};
use crate::routes::ToolJobState;
use flate2::read::GzDecoder;
use futures_util::StreamExt;
use reqwest::Client;
use serde::{Deserialize, Serialize};
use serde_json::{json, Value};
use sha2::{Digest, Sha512};
use std::collections::{BTreeMap, HashMap};
use std::fs::{self, File};
use std::io::{Cursor, Read, Write};
use std::os::unix::fs::PermissionsExt;
use std::path::{Path, PathBuf};
use std::process::Stdio;
use std::sync::{Arc, Mutex as StdMutex};
use std::time::{Duration, SystemTime, UNIX_EPOCH};
use tar::Archive;
use tokio::io::{AsyncBufReadExt, AsyncReadExt, AsyncWriteExt, BufReader};
use tokio::process::{Child, ChildStdin, Command};
use tokio::sync::Mutex;
use zip::write::SimpleFileOptions;
use zip::{CompressionMethod, ZipArchive, ZipWriter};

pub const AGY_PROVIDER_ID: &str = "agy";
pub const AGY_PROVIDER_NAME: &str = "Agy Account";
const AGY_MANIFEST_BASE_URL: &str =
    "https://antigravity-cli-auto-updater-974169037036.us-central1.run.app/manifests";

fn agy_manifest_url() -> String {
    let arch = match std::env::consts::ARCH {
        "x86_64" => "amd64",
        _ => "arm64",
    };
    format!("{AGY_MANIFEST_BASE_URL}/linux_{arch}.json")
}

fn is_musl_without_glibc() -> bool {
    let has_musl = Path::new("/lib/libc.musl-aarch64.so.1").exists()
        || Path::new("/lib/libc.musl-x86_64.so.1").exists();
    let has_glibc = Path::new("/lib/ld-linux-aarch64.so.1").exists()
        || Path::new("/lib64/ld-linux-x86-64.so.2").exists();
    has_musl && !has_glibc
}

const AGY_TOKEN_FILE: &str = "antigravity-oauth-token-unified";
const VAULT_ENTRY_LIMIT: usize = 4 * 1024 * 1024;
const AGY_AUTH_FILES: [&str; 10] = [
    "antigravity-oauth-token-unified",
    "antigravity-oauth-token-unified-session",
    "installation_id",
    "jetski_state.pbtxt",
    "antigravity_state.pbtxt",
    "settings.json",
    "cache/default_project_id.txt",
    "cache/onboarding.json",
    "google_accounts.json",
    "oauth_creds.json",
];

/// Applies the container-safe environment required by the Go-based `agy` binary:
/// - `GODEBUG=netdns=cgo`: forces glibc DNS resolution inside Droidspaces Linux containers
/// - `AGY_AUTO_UPDATE=0`: prevents background self-update stalls on every invocation
/// - strips Gemini/Google API-key env vars so OAuth auth isn't hijacked
pub(crate) fn configure_agy_cmd(cmd: &mut Command, home: &Path) {
    let base_path = std::env::var("PATH").unwrap_or_default();
    let path_val = if base_path.contains("/usr/local/bin") {
        base_path
    } else if base_path.is_empty() {
        "/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin".to_string()
    } else {
        format!("/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin:{base_path}")
    };
    cmd.env("HOME", home)
        .env("PATH", path_val)
        .env("GODEBUG", "netdns=cgo")
        .env("AGY_AUTO_UPDATE", "0")
        .env("NO_COLOR", "1")
        .env("LANG", "C.UTF-8")
        .env("TERM", "xterm-256color")
        .env_remove("GEMINI_API_KEY")
        .env_remove("GOOGLE_API_KEY")
        .env_remove("GOOGLE_GEMINI_BASE_URL")
        .kill_on_drop(true);
}

/// The same environment as `configure_agy_cmd`, for the shared ACP launcher.
pub(crate) fn agy_cmd_env(home: &Path) -> Vec<(String, String)> {
    let mut cmd = Command::new("agy");
    configure_agy_cmd(&mut cmd, home);
    cmd.as_std()
        .get_envs()
        .filter_map(|(k, v)| Some((k.to_str()?.to_string(), v?.to_str()?.to_string())))
        .collect()
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
pub struct AgyCatalogModel {
    pub id: String,
    pub name: String,
    #[serde(default)]
    pub efforts: Vec<String>,
    /// Maps normalized effort ("low"|"medium"|"high"|"xhigh"|"max") -> raw agy model id
    #[serde(default)]
    pub variant_map: BTreeMap<String, String>,
    pub default_raw_id: String,
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
pub struct AgyStateFile {
    #[serde(default)]
    pub active_profile_id: Option<String>,
    #[serde(default)]
    pub profile_emails: BTreeMap<String, String>,
    #[serde(default)]
    pub cached_models: Vec<AgyCatalogModel>,
    #[serde(default)]
    pub cached_latest_version: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct AgyAccountView {
    pub id: String,
    pub email: String,
    pub active: bool,
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
pub struct AgyOAuthState {
    pub active: bool,
    pub profile_id: String,
    pub auth_url: Option<String>,
    pub status_message: String,
    pub verifying: bool,
    pub error: Option<String>,
}

#[derive(Default)]
struct OAuthRuntime {
    child: Option<Child>,
    stdin: Option<ChildStdin>,
    state: AgyOAuthState,
}

#[derive(Clone, Default)]
pub struct AgyOAuthManager {
    inner: Arc<Mutex<OAuthRuntime>>,
}

#[derive(Debug, Default, Serialize, Deserialize)]
struct VaultManifest {
    #[serde(default)]
    version: i32,
    #[serde(rename = "activeProfile", default)]
    active_profile: String,
    #[serde(rename = "profileEmails", default)]
    profile_emails: HashMap<String, String>,
    #[serde(rename = "exportedAt", default)]
    exported_at: u64,
}

pub fn find_agy_binary(paths: &DaemonPaths) -> Option<PathBuf> {
    let candidates = [
        paths.bin_dir.join("agy"),
        PathBuf::from("/usr/local/bin/agy"),
        paths.home_dir.join(".local/bin/agy"),
        PathBuf::from("/usr/bin/agy"),
    ];
    candidates.into_iter().find(|p| p.is_file())
}

pub fn agy_live_auth_dir(paths: &DaemonPaths) -> PathBuf {
    paths.home_dir.join(".gemini/antigravity-cli")
}

pub fn agy_profiles_root(paths: &DaemonPaths) -> PathBuf {
    paths.home_dir.join(".agy-profiles")
}

pub fn agy_profile_home(paths: &DaemonPaths, profile_id: &str) -> PathBuf {
    agy_profiles_root(paths).join(profile_id)
}

pub fn agy_profile_auth_dir(paths: &DaemonPaths, profile_id: &str) -> PathBuf {
    agy_profile_home(paths, profile_id).join(".gemini/antigravity-cli")
}

pub fn has_agy_token(auth_dir: &Path) -> bool {
    let p = auth_dir.join(AGY_TOKEN_FILE);
    fs::metadata(&p).map(|m| m.is_file() && m.len() > 0).unwrap_or(false)
}

fn agy_state_file(paths: &DaemonPaths) -> PathBuf {
    paths.data_dir.join("agy_accounts.json")
}

pub fn load_agy_state(paths: &DaemonPaths) -> AgyStateFile {
    let mut state: AgyStateFile = fs::read_to_string(agy_state_file(paths))
        .ok()
        .and_then(|s| serde_json::from_str(&s).ok())
        .unwrap_or_default();

    // Auto-bootstrap live ~/.gemini/antigravity-cli token into slot "1" if no profile exists yet
    let existing = discover_signed_in_slots(paths);
    let live = agy_live_auth_dir(paths);
    if existing.is_empty() && has_agy_token(&live) {
        let slot = "1".to_string();
        let _ = copy_agy_auth_bundle(&live, &agy_profile_auth_dir(paths, &slot));
        state.active_profile_id = Some(slot);
        save_agy_state(paths, &state);
    } else if !existing.is_empty() {
        let active_valid = state
            .active_profile_id
            .as_deref()
            .is_some_and(|id| existing.iter().any(|x| x == id));
        if !active_valid {
            state.active_profile_id = Some(existing[0].clone());
            save_agy_state(paths, &state);
        }
    } else {
        state.active_profile_id = None;
    }

    state
}

pub fn save_agy_state(paths: &DaemonPaths, state: &AgyStateFile) {
    let _ = paths.ensure_dirs();
    if let Ok(raw) = serde_json::to_string_pretty(state) {
        let _ = atomic_write(&agy_state_file(paths), raw.as_bytes(), 0o600);
    }
}

pub fn discover_signed_in_slots(paths: &DaemonPaths) -> Vec<String> {
    let root = agy_profiles_root(paths);
    let mut slots = Vec::new();
    if let Ok(rd) = fs::read_dir(&root) {
        for entry in rd.flatten() {
            if !entry.path().is_dir() {
                continue;
            }
            let Some(name) = entry.file_name().to_str().map(String::from) else {
                continue;
            };
            if name.is_empty() || name.starts_with('.') || name.contains('/') || name.contains("..") {
                continue;
            }
            if has_agy_token(&agy_profile_auth_dir(paths, &name)) {
                slots.push(name);
            }
        }
    }
    slots.sort_by(|a, b| {
        match (a.parse::<u32>(), b.parse::<u32>()) {
            (Ok(na), Ok(nb)) => na.cmp(&nb),
            _ => a.cmp(b),
        }
    });
    slots
}

pub fn next_free_profile_id(paths: &DaemonPaths) -> String {
    let used = discover_signed_in_slots(paths);
    for n in 1u32..=999 {
        let cand = n.to_string();
        if !used.iter().any(|u| u == &cand) {
            return cand;
        }
    }
    format!("acct-{}", &uuid::Uuid::new_v4().to_string()[..6])
}

pub fn list_signed_in_accounts(paths: &DaemonPaths) -> Vec<AgyAccountView> {
    let state = load_agy_state(paths);
    let slots = discover_signed_in_slots(paths);
    slots
        .into_iter()
        .map(|id| {
            let email = state
                .profile_emails
                .get(&id)
                .cloned()
                .filter(|s| !s.trim().is_empty())
                .unwrap_or_else(|| format!("Account #{id}"));
            let active = state.active_profile_id.as_deref() == Some(id.as_str());
            AgyAccountView { id, email, active }
        })
        .collect()
}

pub fn copy_agy_auth_bundle(src_dir: &Path, dst_dir: &Path) -> Result<(), String> {
    fs::create_dir_all(dst_dir).map_err(|e| format!("Failed creating {}: {e}", dst_dir.display()))?;
    for rel in AGY_AUTH_FILES {
        let src = src_dir.join(rel);
        let dst = dst_dir.join(rel);
        if src.is_file() {
            if let Some(parent) = dst.parent() {
                let _ = fs::create_dir_all(parent);
            }
            let bytes = fs::read(&src).map_err(|e| format!("Failed reading {}: {e}", src.display()))?;
            atomic_write(&dst, &bytes, 0o600)
                .map_err(|e| format!("Failed writing {}: {e}", dst.display()))?;
        } else if dst.exists() {
            let _ = fs::remove_file(&dst);
        }
    }
    Ok(())
}

pub fn clear_agy_auth_dir(dir: &Path) {
    for rel in AGY_AUTH_FILES {
        let p = dir.join(rel);
        if p.exists() {
            let _ = fs::remove_file(&p);
        }
    }
}

pub fn switch_agy_account(paths: &DaemonPaths, profile_id: &str) -> Result<(), String> {
    let clean = profile_id.trim();
    if clean.is_empty() || clean.contains('/') || clean.contains("..") {
        return Err("Invalid profile id".to_string());
    }
    let target_dir = agy_profile_auth_dir(paths, clean);
    if !has_agy_token(&target_dir) {
        return Err(format!("Account '{clean}' is not signed in"));
    }
    let mut state = load_agy_state(paths);
    // Sync current live auth back to previous active slot before switching
    if let Some(prev) = state.active_profile_id.clone() {
        let live = agy_live_auth_dir(paths);
        if prev != clean && has_agy_token(&live) {
            let _ = copy_agy_auth_bundle(&live, &agy_profile_auth_dir(paths, &prev));
        }
    }
    copy_agy_auth_bundle(&target_dir, &agy_live_auth_dir(paths))?;
    state.active_profile_id = Some(clean.to_string());
    save_agy_state(paths, &state);
    Ok(())
}

pub fn logout_agy_account(paths: &DaemonPaths, profile_id: &str) {
    let clean = profile_id.trim();
    if clean.is_empty() || clean.contains('/') || clean.contains("..") {
        return;
    }
    let mut state = load_agy_state(paths);
    clear_agy_auth_dir(&agy_profile_auth_dir(paths, clean));
    let _ = fs::remove_dir_all(agy_profile_home(paths, clean));
    state.profile_emails.remove(clean);

    if state.active_profile_id.as_deref() == Some(clean) {
        clear_agy_auth_dir(&agy_live_auth_dir(paths));
        let remaining = discover_signed_in_slots(paths);
        if let Some(next_id) = remaining.into_iter().next() {
            let _ = copy_agy_auth_bundle(&agy_profile_auth_dir(paths, &next_id), &agy_live_auth_dir(paths));
            state.active_profile_id = Some(next_id);
        } else {
            state.active_profile_id = None;
        }
    }
    save_agy_state(paths, &state);
}

fn read_zip_limited<R: Read>(mut reader: R) -> Result<Vec<u8>, String> {
    let mut out = Vec::new();
    let mut buf = [0u8; 8192];
    loop {
        let n = reader.read(&mut buf).map_err(|e| format!("ZIP read error: {e}"))?;
        if n == 0 {
            return Ok(out);
        }
        if out.len() + n > VAULT_ENTRY_LIMIT {
            return Err("Backup entry exceeds size limit".to_string());
        }
        out.extend_from_slice(&buf[..n]);
    }
}

pub fn export_agy_vault_zip(paths: &DaemonPaths) -> Result<(Vec<u8>, usize), String> {
    let state = load_agy_state(paths);
    if let Some(ref active) = state.active_profile_id {
        let live = agy_live_auth_dir(paths);
        if has_agy_token(&live) {
            let _ = copy_agy_auth_bundle(&live, &agy_profile_auth_dir(paths, active));
        }
    }

    let slots = discover_signed_in_slots(paths);
    if slots.is_empty() {
        return Err("No signed-in Agy account to backup".to_string());
    }

    let mut zip = ZipWriter::new(Cursor::new(Vec::new()));
    let opts = SimpleFileOptions::default().compression_method(CompressionMethod::Deflated);
    let mut emails_out = HashMap::new();

    for slot in &slots {
        let dir = agy_profile_auth_dir(paths, slot);
        if let Some(em) = state.profile_emails.get(slot) {
            if !em.trim().is_empty() {
                emails_out.insert(slot.clone(), em.clone());
            }
        }
        for rel in AGY_AUTH_FILES {
            let src = dir.join(rel);
            if !src.is_file() {
                continue;
            }
            let bytes = fs::read(&src).map_err(|e| format!("Read auth file failed: {e}"))?;
            zip.start_file(format!("profiles/{slot}/{rel}"), opts)
                .map_err(|e| format!("ZIP write error: {e}"))?;
            zip.write_all(&bytes)
                .map_err(|e| format!("ZIP write error: {e}"))?;
        }
    }

    let now_ms = SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_millis() as u64)
        .unwrap_or(0);
    let manifest = VaultManifest {
        version: 1,
        active_profile: state
            .active_profile_id
            .clone()
            .unwrap_or_else(|| slots[0].clone()),
        profile_emails: emails_out,
        exported_at: now_ms,
    };
    let manifest_json = serde_json::to_vec_pretty(&manifest)
        .map_err(|e| format!("Manifest encode error: {e}"))?;
    zip.start_file("manifest.json", opts)
        .map_err(|e| format!("ZIP write error: {e}"))?;
    zip.write_all(&manifest_json)
        .map_err(|e| format!("ZIP write error: {e}"))?;
    let cursor = zip.finish().map_err(|e| format!("ZIP finish error: {e}"))?;

    Ok((cursor.into_inner(), slots.len()))
}

pub fn import_agy_vault_zip(paths: &DaemonPaths, zip_bytes: &[u8]) -> Result<usize, String> {
    let mut archive = ZipArchive::new(Cursor::new(zip_bytes))
        .map_err(|e| format!("Invalid backup ZIP: {e}"))?;

    let mut staged: BTreeMap<String, BTreeMap<String, Vec<u8>>> = BTreeMap::new();
    let mut manifest = VaultManifest::default();

    for i in 0..archive.len() {
        let entry = archive
            .by_index(i)
            .map_err(|e| format!("ZIP entry error: {e}"))?;
        if entry.is_dir() {
            continue;
        }
        let raw_name = entry
            .name()
            .map_err(|e| format!("ZIP entry name error: {e}"))?
            .into_owned();
        let name = raw_name
            .trim_start_matches('/')
            .trim_start_matches("./")
            .to_string();
        if name.contains("..") {
            continue;
        }
        if name == "manifest.json" {
            let bytes = read_zip_limited(entry)?;
            if let Ok(parsed) = serde_json::from_slice::<VaultManifest>(&bytes) {
                manifest = parsed;
            }
            continue;
        }
        if let Some(rest) = name.strip_prefix("profiles/") {
            if let Some((slot, rel)) = rest.split_once('/') {
                let valid_slot = !slot.is_empty()
                    && slot.len() <= 32
                    && slot.bytes().all(|b| b.is_ascii_alphanumeric() || b == b'-' || b == b'_');
                if valid_slot && AGY_AUTH_FILES.contains(&rel) {
                    let bytes = read_zip_limited(entry)?;
                    staged
                        .entry(slot.to_string())
                        .or_default()
                        .insert(rel.to_string(), bytes);
                }
            }
        }
    }

    let usable: BTreeMap<String, BTreeMap<String, Vec<u8>>> = staged
        .into_iter()
        .filter(|(_, files)| {
            files
                .get(AGY_TOKEN_FILE)
                .map(|b| !b.is_empty())
                .unwrap_or(false)
        })
        .collect();

    if usable.is_empty() {
        return Err("Invalid backup ZIP: no Agy account tokens found".to_string());
    }

    let mut state = load_agy_state(paths);
    for (slot, files) in &usable {
        let dir = agy_profile_auth_dir(paths, slot);
        clear_agy_auth_dir(&dir);
        for (rel, data) in files {
            atomic_write(&dir.join(rel), data, 0o600)
                .map_err(|e| format!("Failed writing restored file: {e}"))?;
        }
        if let Some(em) = manifest.profile_emails.get(slot) {
            if !em.trim().is_empty() {
                state.profile_emails.insert(slot.clone(), em.trim().to_string());
            }
        }
    }

    let chosen = if usable.contains_key(&manifest.active_profile) {
        manifest.active_profile
    } else {
        usable.keys().next().cloned().unwrap_or_else(|| "1".to_string())
    };
    copy_agy_auth_bundle(&agy_profile_auth_dir(paths, &chosen), &agy_live_auth_dir(paths))
        .map_err(|e| format!("Failed activating restored account: {e}"))?;
    state.active_profile_id = Some(chosen);
    save_agy_state(paths, &state);
    Ok(usable.len())
}

// ---------------------------------------------------------------------------
// Live Email, Models Catalog, and Quota Usage
// ---------------------------------------------------------------------------

fn strip_ansi(raw: &str) -> String {
    let re = regex::Regex::new(r"\x1b\[[0-9;?]*[A-Za-z]|\r").unwrap();
    re.replace_all(raw, "\n").to_string()
}

fn extract_email_from_text(text: &str) -> Option<String> {
    let re = regex::Regex::new(r"[A-Za-z0-9._%+\-]+@[A-Za-z0-9.\-]+\.[A-Za-z]{2,}").ok()?;
    re.find(text).map(|m| m.as_str().to_string())
}

fn extract_https_url(line: &str) -> Option<String> {
    let start = line.find("https://")?;
    let rest = &line[start..];
    let end = rest
        .find(|c: char| c.is_whitespace() || matches!(c, '"' | '\'' | ')' | '>' | ']'))
        .unwrap_or(rest.len());
    let url = rest[..end].trim();
    if url.len() > 12 {
        Some(url.to_string())
    } else {
        None
    }
}

pub async fn probe_profile_email(paths: &DaemonPaths, profile_id: &str) -> Option<String> {
    let bin = find_agy_binary(paths)?;
    let state = load_agy_state(paths);
    let home = if state.active_profile_id.as_deref() == Some(profile_id) {
        paths.home_dir.clone()
    } else {
        agy_profile_home(paths, profile_id)
    };
    let mut cmd = Command::new(bin);
    cmd.args(["login", "--status"]).stdin(Stdio::null());
    configure_agy_cmd(&mut cmd, &home);
    let out = tokio::time::timeout(Duration::from_secs(20), cmd.output())
        .await
        .ok()?
        .ok()?;
    let combined = format!(
        "{}\n{}",
        String::from_utf8_lossy(&out.stdout),
        String::from_utf8_lossy(&out.stderr)
    );
    let email = extract_email_from_text(&combined)?;
    let mut next_state = load_agy_state(paths);
    next_state
        .profile_emails
        .insert(profile_id.to_string(), email.clone());
    save_agy_state(paths, &next_state);
    Some(email)
}

pub async fn refresh_missing_emails(paths: &DaemonPaths) {
    let state = load_agy_state(paths);
    let slots = discover_signed_in_slots(paths);
    for slot in slots {
        let has_email = state
            .profile_emails
            .get(&slot)
            .is_some_and(|e| e.contains('@'));
        if !has_email {
            let _ = probe_profile_email(paths, &slot).await;
        }
    }
}

pub fn parse_agy_models_output(raw: &str) -> Vec<AgyCatalogModel> {
    let clean = strip_ansi(raw);
    let mut groups: Vec<AgyCatalogModel> = Vec::new();
    let effort_suffixes: [(&str, &str); 5] = [
        ("-xhigh", "xhigh"),
        ("-max", "max"),
        ("-high", "high"),
        ("-medium", "medium"),
        ("-low", "low"),
    ];
    let effort_rank = |e: &str| match e {
        "low" => 1,
        "medium" => 2,
        "high" => 3,
        "xhigh" => 4,
        "max" => 5,
        _ => 9,
    };

    for line in clean.lines() {
        let trimmed = line.trim();
        if trimmed.is_empty()
            || trimmed.starts_with("Fetching")
            || trimmed.contains("Fetching available models")
        {
            continue;
        }
        let mut parts = trimmed.splitn(2, char::is_whitespace);
        let raw_id = parts.next().unwrap_or("").trim();
        let display_raw = parts.next().unwrap_or("").trim();
        if raw_id.is_empty()
            || !raw_id.bytes().all(|b| b.is_ascii_alphanumeric() || matches!(b, b'-' | b'_' | b'.'))
            || !raw_id.contains('-')
        {
            continue;
        }

        let mut matched_effort: Option<&str> = None;
        let mut base_id = raw_id.to_string();
        for (suf, eff) in effort_suffixes {
            if let Some(stripped) = raw_id.strip_suffix(suf) {
                if !stripped.is_empty() {
                    base_id = stripped.to_string();
                    matched_effort = Some(eff);
                    break;
                }
            }
        }

        let base_name = if !display_raw.is_empty() {
            if matched_effort.is_some() {
                // Strip trailing "(High)" / "(XHigh)" / "(Medium)" / "(Low)" / "(Max)"
                if let Some(idx) = display_raw.rfind(" (") {
                    display_raw[..idx].trim().to_string()
                } else {
                    display_raw.to_string()
                }
            } else {
                display_raw.to_string()
            }
        } else {
            base_id.clone()
        };

        if let Some(existing) = groups.iter_mut().find(|g| g.id == base_id) {
            if let Some(eff) = matched_effort {
                if !existing.efforts.iter().any(|x| x == eff) {
                    existing.efforts.push(eff.to_string());
                }
                existing.variant_map.insert(eff.to_string(), raw_id.to_string());
            }
        } else {
            let mut variant_map = BTreeMap::new();
            let mut efforts = Vec::new();
            if let Some(eff) = matched_effort {
                efforts.push(eff.to_string());
                variant_map.insert(eff.to_string(), raw_id.to_string());
            }
            groups.push(AgyCatalogModel {
                id: base_id,
                name: base_name,
                efforts,
                variant_map,
                default_raw_id: raw_id.to_string(),
            });
        }
    }

    for g in &mut groups {
        g.efforts.sort_by_key(|e| effort_rank(e));
        if let Some(pref) = g
            .variant_map
            .get("medium")
            .or_else(|| g.variant_map.get("high"))
            .or_else(|| g.variant_map.values().next())
        {
            g.default_raw_id = pref.clone();
        }
    }
    groups
}

pub async fn fetch_and_cache_agy_models(paths: &DaemonPaths) -> Vec<AgyCatalogModel> {
    let Some(bin) = find_agy_binary(paths) else {
        return Vec::new();
    };
    if !has_agy_token(&agy_live_auth_dir(paths)) {
        return Vec::new();
    }
    let mut cmd = Command::new(bin);
    cmd.arg("models").stdin(Stdio::null());
    configure_agy_cmd(&mut cmd, &paths.home_dir);
    let out = tokio::time::timeout(Duration::from_secs(45), cmd.output()).await;

    if let Ok(Ok(o)) = out {
        let text = format!(
            "{}\n{}",
            String::from_utf8_lossy(&o.stdout),
            String::from_utf8_lossy(&o.stderr)
        );
        let parsed = parse_agy_models_output(&text);
        if !parsed.is_empty() {
            let mut state = load_agy_state(paths);
            state.cached_models = parsed.clone();
            save_agy_state(paths, &state);
            return parsed;
        }
    }
    load_agy_state(paths).cached_models
}

pub fn cached_agy_models(paths: &DaemonPaths) -> Vec<AgyCatalogModel> {
    let state = load_agy_state(paths);
    if !state.cached_models.is_empty() {
        return state.cached_models;
    }
    // Sensible built-in fallback until first `agy models` fetch completes
    parse_agy_models_output(
        "gemini-4-neon-low Gemini Neon (Low)\n\
         gemini-4-neon-medium Gemini Neon (Medium)\n\
         gemini-4-neon-high Gemini Neon (High)\n\
         gemini-4-neon-xhigh Gemini Neon (XHigh)\n\
         gemini-4-carbon-low Gemini Carbon (Low)\n\
         gemini-4-carbon-medium Gemini Carbon (Medium)\n\
         gemini-4-carbon-high Gemini Carbon (High)\n\
         gemini-helium-low Gemini Helium (Low)\n\
         gemini-helium-medium Gemini Helium (Medium)\n\
         gemini-helium-high Gemini Helium (High)\n\
         gemini-helium-xhigh Gemini Helium (XHigh)\n\
         claude-opus-5-5-low Claude Opus 5.5 (Low)\n\
         claude-opus-5-5-medium Claude Opus 5.5 (Medium)\n\
         claude-opus-5-5-high Claude Opus 5.5 (High)\n\
         claude-sonnet-5-5-low Claude Sonnet 5.5 (Low)\n\
         claude-sonnet-5-5-medium Claude Sonnet 5.5 (Medium)\n\
         claude-sonnet-5-5-high Claude Sonnet 5.5 (High)\n",
    )
}

pub fn agy_model_efforts(paths: &DaemonPaths, model_ref: &str) -> Option<Vec<String>> {
    let raw = model_ref
        .trim()
        .strip_prefix("agy/")?;
    let models = cached_agy_models(paths);
    let m = models
        .iter()
        .find(|m| m.id == raw || m.default_raw_id == raw || m.variant_map.values().any(|v| v == raw))?;
    Some(m.efforts.clone())
}

pub fn agy_model_display_name(paths: &DaemonPaths, base_id: &str) -> String {
    cached_agy_models(paths)
        .into_iter()
        .find(|m| m.id == base_id)
        .map(|m| m.name)
        .unwrap_or_else(|| base_id.to_string())
}

pub fn resolve_agy_raw_model_id(paths: &DaemonPaths, model_ref: &str, effort: &str) -> String {
    let raw = model_ref.trim().strip_prefix("agy/").unwrap_or(model_ref.trim());
    let models = cached_agy_models(paths);
    if let Some(m) = models.iter().find(|m| m.id == raw) {
        let eff = effort.trim().to_ascii_lowercase();
        if let Some(exact) = m.variant_map.get(&eff) {
            return exact.clone();
        }
        return m.default_raw_id.clone();
    }
    raw.to_string()
}

pub fn build_virtual_provider(paths: &DaemonPaths) -> Option<CustomProvider> {
    if find_agy_binary(paths).is_none() {
        return None;
    }
    let accounts = list_signed_in_accounts(paths);
    if accounts.is_empty() {
        return None;
    }
    let catalog = cached_agy_models(paths);
    let models: Vec<String> = catalog.iter().map(|m| m.id.clone()).collect();
    let default_model = models.first().cloned().unwrap_or_else(|| "gemini-4-neon".to_string());
    Some(CustomProvider {
        id: AGY_PROVIDER_ID.to_string(),
        name: AGY_PROVIDER_NAME.to_string(),
        api_mode: ApiMode::GeminiCompatible,
        base_url: "local://agy".to_string(),
        headers: BTreeMap::new(),
        disabled_headers: Vec::new(),
        api_key: String::new(),
        extra_api_keys: Vec::new(),
        models,
        default_model,
        enabled: true,
    })
}

pub async fn fetch_agy_usage(paths: &DaemonPaths, profile_id: Option<&str>) -> Value {
    let Some(bin) = find_agy_binary(paths) else {
        return json!({ "error": "Antigravity CLI (agy) is not installed in this container" });
    };
    let state = load_agy_state(paths);
    let target_id = profile_id
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .map(String::from)
        .or_else(|| state.active_profile_id.clone());

    let Some(pid) = target_id else {
        return json!({ "error": "No signed-in Agy account" });
    };
    let is_active = state.active_profile_id.as_deref() == Some(pid.as_str());
    let home = if is_active {
        paths.home_dir.clone()
    } else {
        agy_profile_home(paths, &pid)
    };
    let email = match state.profile_emails.get(&pid).cloned().filter(|e| e.contains('@')) {
        Some(e) => Some(e),
        None => probe_profile_email(paths, &pid).await,
    };

    let mut cmd = Command::new(bin);
    cmd.args(["usage", "--json"]).stdin(Stdio::null());
    configure_agy_cmd(&mut cmd, &home);
    let out = tokio::time::timeout(Duration::from_secs(45), cmd.output()).await;

    match out {
        Ok(Ok(o)) => {
            let raw = String::from_utf8_lossy(&o.stdout);
            if let Some(idx) = raw.find('{') {
                if let Ok(mut parsed) = serde_json::from_str::<Value>(&raw[idx..]) {
                    if let Some(obj) = parsed.as_object_mut() {
                        obj.insert("profile_id".to_string(), Value::String(pid));
                        if let Some(em) = email {
                            obj.entry("email".to_string()).or_insert(Value::String(em));
                        }
                    }
                    return parsed;
                }
            }
            let stderr_txt = String::from_utf8_lossy(&o.stderr).trim().to_string();
            let stdout_txt = raw.trim().to_string();
            let err = if !stderr_txt.is_empty() {
                stderr_txt
            } else if !stdout_txt.is_empty() {
                stdout_txt
            } else {
                "Failed to parse agy usage output".to_string()
            };
            json!({ "error": err })
        }
        Ok(Err(e)) => json!({ "error": format!("Failed running agy usage: {e}") }),
        Err(_) => json!({ "error": "agy usage timed out (45s)" }),
    }
}

fn normalize_version_str(raw: &str) -> Option<String> {
    let token = raw
        .split_whitespace()
        .find(|s| s.chars().any(|c| c.is_ascii_digit()))?
        .trim()
        .trim_start_matches('v')
        .trim_end_matches(|c: char| !c.is_ascii_alphanumeric() && c != '.' && c != '-')
        .to_string();
    if token.is_empty() {
        None
    } else {
        Some(token)
    }
}

pub async fn detect_installed_version(paths: &DaemonPaths) -> Option<String> {
    let bin = find_agy_binary(paths)?;
    let mut cmd = Command::new(&bin);
    cmd.arg("--version")
        .stdin(Stdio::null())
        .stdout(Stdio::piped())
        .stderr(Stdio::piped());
    configure_agy_cmd(&mut cmd, &paths.home_dir);
    let out = tokio::time::timeout(Duration::from_secs(6), cmd.output()).await;
    if let Ok(Ok(o)) = out {
        if o.status.success() {
            let stdout = String::from_utf8_lossy(&o.stdout);
            if let Some(ver) = normalize_version_str(&stdout) {
                return Some(ver);
            }
            let stderr = String::from_utf8_lossy(&o.stderr);
            if let Some(ver) = normalize_version_str(&stderr) {
                return Some(ver);
            }
        }
    }
    None
}

async fn fetch_latest_agy_release(http: &Client) -> Result<(String, String, Option<String>), String> {
    let manifest_url = agy_manifest_url();
    let resp = http
        .get(&manifest_url)
        .header("User-Agent", "SevensinsCode")
        .timeout(Duration::from_secs(15))
        .send()
        .await
        .map_err(|e| format!("Failed checking Google Antigravity release manifest: {e}"))?;
    if !resp.status().is_success() {
        return Err(format!(
            "Release manifest API returned HTTP {}",
            resp.status()
        ));
    }
    let val: Value = resp
        .json()
        .await
        .map_err(|e| format!("Invalid release manifest JSON: {e}"))?;
    let version = val
        .get("version")
        .and_then(Value::as_str)
        .and_then(normalize_version_str)
        .unwrap_or_default();
    let url = val
        .get("url")
        .and_then(Value::as_str)
        .map(|s| s.trim().to_string())
        .filter(|s| !s.is_empty())
        .ok_or_else(|| "Release manifest missing download url".to_string())?;
    let sha512 = val
        .get("sha512")
        .and_then(Value::as_str)
        .map(|s| s.trim().to_ascii_lowercase())
        .filter(|s| s.len() == 128);
    Ok((version, url, sha512))
}

fn update_agy_job(
    jobs: &Arc<StdMutex<HashMap<String, ToolJobState>>>,
    action: &str,
    status: &str,
    phase: &str,
    progress: f32,
    log_line: Option<&str>,
    error: Option<String>,
) {
    if let Ok(mut map) = jobs.lock() {
        let entry = map
            .entry(AGY_PROVIDER_ID.to_string())
            .or_insert_with(|| ToolJobState {
                tool_id: AGY_PROVIDER_ID.to_string(),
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
        entry.progress = progress.clamp(0.0, 1.0);
        if let Some(line) = log_line {
            if !entry.log.is_empty() {
                entry.log.push('\n');
            }
            entry.log.push_str(line);
        }
        entry.error = error;
    }
}

fn extract_agy_binary_from_tgz(archive: &Path, dest: &Path) -> Result<bool, String> {
    let file = File::open(archive).map_err(|e| format!("Failed opening archive: {e}"))?;
    let gz = GzDecoder::new(file);
    let mut tar = Archive::new(gz);
    let entries = tar
        .entries()
        .map_err(|e| format!("Failed reading tar entries: {e}"))?;
    for entry_res in entries {
        let mut entry = entry_res.map_err(|e| format!("Invalid tar entry: {e}"))?;
        if !entry.header().entry_type().is_file() {
            continue;
        }
        let path = entry
            .path()
            .map_err(|e| format!("Invalid tar entry path: {e}"))?;
        let fname = path.file_name().and_then(|s| s.to_str()).unwrap_or("");
        if fname == "antigravity" || fname == "agy" {
            if let Some(parent) = dest.parent() {
                fs::create_dir_all(parent).map_err(|e| e.to_string())?;
            }
            let tmp = dest.with_extension("tmp");
            let mut out = File::create(&tmp).map_err(|e| format!("Failed creating temp binary: {e}"))?;
            std::io::copy(&mut entry, &mut out)
                .map_err(|e| format!("Failed extracting agy binary: {e}"))?;
            out.flush().map_err(|e| e.to_string())?;
            drop(out);
            fs::set_permissions(&tmp, fs::Permissions::from_mode(0o755))
                .map_err(|e| format!("Failed chmod agy binary: {e}"))?;
            fs::rename(&tmp, dest).map_err(|e| format!("Failed installing agy binary: {e}"))?;
            return Ok(true);
        }
    }
    Ok(false)
}

pub async fn install_or_update_binary(
    paths: &DaemonPaths,
    http: &Client,
    jobs: &Arc<StdMutex<HashMap<String, ToolJobState>>>,
    action: &str,
) -> Result<String, String> {
    if is_musl_without_glibc() {
        return Err(
            "Official Linux agy binary requires glibc (Ubuntu/Debian/Arch/Fedora). Alpine/musl containers are not supported."
                .to_string(),
        );
    }
    let _ = paths.ensure_dirs();
    let _ = fs::create_dir_all(&paths.bin_dir);
    let tmp_dir = paths.data_dir.join("tmp");
    let _ = fs::create_dir_all(&tmp_dir);

    update_agy_job(
        jobs,
        action,
        "running",
        "Checking official Google Linux release...",
        0.06,
        Some("Fetching official Linux manifest from Google..."),
        None,
    );
    let (tag, url, expected_sha512) = fetch_latest_agy_release(http).await?;
    let label_tag = if tag.is_empty() {
        "latest".to_string()
    } else {
        format!("v{tag}")
    };
    update_agy_job(
        jobs,
        action,
        "running",
        &format!("Downloading Linux agy binary ({label_tag})..."),
        0.12,
        Some(&format!("Downloading official Linux build ({label_tag})...")),
        None,
    );

    let resp = http
        .get(&url)
        .header("User-Agent", "SevensinsCode")
        .send()
        .await
        .map_err(|e| format!("Download failed: {e}"))?;
    if !resp.status().is_success() {
        return Err(format!("Download failed with HTTP {}", resp.status()));
    }
    let total = resp.content_length().unwrap_or(0);
    let archive_path = tmp_dir.join("agy-linux.tar.gz");
    let mut file = tokio::fs::File::create(&archive_path)
        .await
        .map_err(|e| format!("Failed creating temp archive: {e}"))?;
    let mut stream = resp.bytes_stream();
    let mut hasher = Sha512::new();
    let mut downloaded: u64 = 0;
    let mut last_logged_mb: u64 = 0;

    while let Some(chunk_res) = stream.next().await {
        let chunk = chunk_res.map_err(|e| format!("Download interrupted: {e}"))?;
        hasher.update(&chunk);
        file.write_all(&chunk)
            .await
            .map_err(|e| format!("Disk write error: {e}"))?;
        downloaded += chunk.len() as u64;
        let mb = downloaded / (1024 * 1024);
        if mb > last_logged_mb {
            last_logged_mb = mb;
            let prog = if total > 0 {
                0.12 + 0.66 * (downloaded as f32 / total as f32).min(1.0)
            } else {
                (0.12 + (mb as f32 / 180.0) * 0.66).min(0.76)
            };
            let phase = if total > 0 {
                format!(
                    "Downloading {:.1} / {:.1} MB",
                    downloaded as f64 / 1_048_576.0,
                    total as f64 / 1_048_576.0
                )
            } else {
                format!("Downloading {:.1} MB", downloaded as f64 / 1_048_576.0)
            };
            update_agy_job(jobs, action, "running", &phase, prog, None, None);
        }
    }
    file.flush().await.map_err(|e| e.to_string())?;
    drop(file);

    if let Some(expected) = expected_sha512 {
        let actual: String = hasher
            .finalize()
            .iter()
            .map(|b| format!("{b:02x}"))
            .collect();
        if actual != expected {
            let _ = fs::remove_file(&archive_path);
            return Err("SHA-512 checksum mismatch on downloaded agy archive".to_string());
        }
    }

    update_agy_job(
        jobs,
        action,
        "running",
        "Extracting Linux agy binary...",
        0.82,
        Some("Checksum verified. Extracting standalone binary into /usr/local/bin/agy..."),
        None,
    );

    let dest = paths.bin_dir.join("agy");
    let archive_clone = archive_path.clone();
    let dest_clone = dest.clone();
    let extracted = tokio::task::spawn_blocking(move || {
        extract_agy_binary_from_tgz(&archive_clone, &dest_clone)
    })
    .await
    .map_err(|e| format!("Extraction task failed: {e}"))??;
    let _ = fs::remove_file(&archive_path);
    if !extracted {
        return Err("antigravity binary not found inside official release archive".to_string());
    }

    update_agy_job(
        jobs,
        action,
        "running",
        "Verifying agy binary...",
        0.92,
        Some("Running agy --version to verify native Linux execution..."),
        None,
    );

    let detected = detect_installed_version(paths).await;
    let Some(final_ver) = detected else {
        let _ = fs::remove_file(&dest);
        return Err(
            "Installed agy binary failed to execute (requires glibc-based ARM64/x86_64 Linux)"
                .to_string(),
        );
    };
    let _ = atomic_write(
        &paths.data_dir.join("agy.version"),
        final_ver.as_bytes(),
        0o644,
    );
    let mut state = load_agy_state(paths);
    if !tag.is_empty() {
        state.cached_latest_version = Some(tag.clone());
    }
    save_agy_state(paths, &state);

    if !list_signed_in_accounts(paths).is_empty() {
        refresh_missing_emails(paths).await;
        let _ = fetch_and_cache_agy_models(paths).await;
    }

    let ver_label = format!("v{final_ver}");
    let done_phase = if action == "update" {
        format!("Updated to {ver_label}")
    } else {
        format!("Installed {ver_label}")
    };
    update_agy_job(
        jobs,
        action,
        "done",
        &done_phase,
        1.0,
        Some(&format!("agy binary ready at {} ({ver_label})", dest.display())),
        None,
    );
    Ok(ver_label)
}

pub async fn uninstall_binary(
    paths: &DaemonPaths,
    jobs: &Arc<StdMutex<HashMap<String, ToolJobState>>>,
) -> Result<(), String> {
    update_agy_job(
        jobs,
        "uninstall",
        "running",
        "Removing agy binary...",
        0.35,
        Some("Removing standalone agy binary (keeping saved accounts intact)..."),
        None,
    );
    let candidates = [
        paths.bin_dir.join("agy"),
        PathBuf::from("/usr/local/bin/agy"),
        paths.home_dir.join(".local/bin/agy"),
    ];
    let mut removed_any = false;
    for p in candidates {
        if p.is_file() {
            fs::remove_file(&p)
                .map_err(|e| format!("Failed removing {}: {e}", p.display()))?;
            removed_any = true;
        }
    }
    let _ = fs::remove_file(paths.data_dir.join("agy.version"));
    let mut state = load_agy_state(paths);
    state.cached_models.clear();
    save_agy_state(paths, &state);

    update_agy_job(
        jobs,
        "uninstall",
        "done",
        if removed_any {
            "Removed agy binary"
        } else {
            "Already removed"
        },
        1.0,
        Some("agy binary removed; signed-in account vault preserved."),
        None,
    );
    Ok(())
}

pub async fn build_overview(
    paths: &DaemonPaths,
    http: &Client,
    check_updates: bool,
    jobs: &Arc<StdMutex<HashMap<String, ToolJobState>>>,
) -> Value {
    let installed = find_agy_binary(paths).is_some();
    let installed_version = if installed {
        detect_installed_version(paths).await
    } else {
        None
    };
    if installed {
        refresh_missing_emails(paths).await;
    }
    let mut state = load_agy_state(paths);
    if check_updates {
        if let Ok((latest_tag, _, _)) = fetch_latest_agy_release(http).await {
            if !latest_tag.is_empty() {
                state.cached_latest_version = Some(latest_tag);
                save_agy_state(paths, &state);
            }
        }
    }
    let latest_version = state.cached_latest_version.clone();
    let binary_runnable = installed && installed_version.is_some();
    let update_available = (installed && !binary_runnable)
        || (binary_runnable
            && is_update_available(installed_version.as_deref(), latest_version.as_deref()));
    let accounts = list_signed_in_accounts(paths);
    let models = if installed && !accounts.is_empty() {
        if state.cached_models.is_empty() {
            fetch_and_cache_agy_models(paths).await
        } else {
            state.cached_models
        }
    } else {
        Vec::new()
    };
    let job = jobs
        .lock()
        .ok()
        .and_then(|m| m.get(AGY_PROVIDER_ID).cloned());
    json!({
        "installed": installed,
        "installed_version": installed_version,
        "latest_version": latest_version,
        "update_available": update_available,
        "active_profile_id": state.active_profile_id,
        "accounts": accounts,
        "models": models,
        "job": job,
    })
}

// ---------------------------------------------------------------------------
// OAuth Login Lifecycle
// ---------------------------------------------------------------------------

impl AgyOAuthManager {
    pub async fn state(&self) -> AgyOAuthState {
        self.inner.lock().await.state.clone()
    }

    pub async fn start_oauth(
        &self,
        paths: DaemonPaths,
        on_done: Arc<dyn Fn() + Send + Sync>,
    ) -> Result<AgyOAuthState, String> {
        self.cancel().await;
        let bin = find_agy_binary(&paths)
            .ok_or_else(|| "Antigravity CLI (agy) is not installed in this container".to_string())?;
        let profile_id = next_free_profile_id(&paths);
        let profile_home = agy_profile_home(&paths, &profile_id);
        fs::create_dir_all(&profile_home).map_err(|e| e.to_string())?;

        let mut cmd = Command::new(bin);
        cmd.args(["login", "--no-browser"])
            .current_dir(&profile_home)
            .stdin(Stdio::piped())
            .stdout(Stdio::piped())
            .stderr(Stdio::piped());
        configure_agy_cmd(&mut cmd, &profile_home);
        let mut child = cmd
            .spawn()
            .map_err(|e| format!("Failed launching agy login: {e}"))?;

        let stdin = child.stdin.take();
        let stdout = child.stdout.take();
        let stderr = child.stderr.take();

        {
            let mut rt = self.inner.lock().await;
            rt.child = Some(child);
            rt.stdin = stdin;
            rt.state = AgyOAuthState {
                active: true,
                profile_id: profile_id.clone(),
                auth_url: None,
                status_message: "Generating Google OAuth login link...".to_string(),
                verifying: false,
                error: None,
            };
        }

        let mgr = self.clone();
        let pid_clone = profile_id.clone();
        tokio::spawn(async move {
            let mgr_out = mgr.clone();
            let out_task = tokio::spawn(async move {
                let mut lines_out = Vec::new();
                if let Some(out) = stdout {
                    let mut lines = BufReader::new(out).lines();
                    while let Ok(Some(line)) = lines.next_line().await {
                        let trimmed = line.trim().to_string();
                        if let Some(url) = extract_https_url(&trimmed) {
                            let mut rt = mgr_out.inner.lock().await;
                            if rt.state.auth_url.is_none() {
                                rt.state.auth_url = Some(url);
                                rt.state.status_message =
                                    "Open the link in browser, sign in, then paste the code below.".to_string();
                            }
                        }
                        lines_out.push(trimmed);
                    }
                }
                lines_out
            });

            let mgr_err = mgr.clone();
            let err_task = tokio::spawn(async move {
                let mut lines_err = Vec::new();
                if let Some(err) = stderr {
                    let mut lines = BufReader::new(err).lines();
                    while let Ok(Some(line)) = lines.next_line().await {
                        let trimmed = line.trim().to_string();
                        if let Some(url) = extract_https_url(&trimmed) {
                            let mut rt = mgr_err.inner.lock().await;
                            if rt.state.auth_url.is_none() {
                                rt.state.auth_url = Some(url);
                                rt.state.status_message =
                                    "Open the link in browser, sign in, then paste the code below.".to_string();
                            }
                        }
                        lines_err.push(trimmed);
                    }
                }
                lines_err
            });

            let mut combined = out_task.await.unwrap_or_default();
            combined.extend(err_task.await.unwrap_or_default());

            let child_opt = mgr.inner.lock().await.child.take();
            let exit_ok = if let Some(mut c) = child_opt {
                c.wait().await.map(|s| s.success()).unwrap_or(false)
            } else {
                false
            };

            let slot_dir = agy_profile_auth_dir(&paths, &pid_clone);
            if exit_ok && has_agy_token(&slot_dir) {
                let _ = copy_agy_auth_bundle(&slot_dir, &agy_live_auth_dir(&paths));
                let email = combined.iter().find_map(|l| extract_email_from_text(l));
                {
                    let mut st = load_agy_state(&paths);
                    st.active_profile_id = Some(pid_clone.clone());
                    if let Some(em) = email {
                        st.profile_emails.insert(pid_clone.clone(), em);
                    }
                    save_agy_state(&paths, &st);
                }
                let _ = probe_profile_email(&paths, &pid_clone).await;
                let _ = fetch_and_cache_agy_models(&paths).await;
                {
                    let mut rt = mgr.inner.lock().await;
                    rt.state = AgyOAuthState::default();
                }
                on_done();
            } else {
                let mut rt = mgr.inner.lock().await;
                if rt.state.active {
                    rt.state.verifying = false;
                    rt.state.error = Some(
                        combined
                            .into_iter()
                            .rev()
                            .find(|s| !s.is_empty())
                            .unwrap_or_else(|| "OAuth sign-in failed".to_string()),
                    );
                }
            }
        });

        Ok(self.state().await)
    }

    pub async fn submit_code(&self, code: &str) -> Result<(), String> {
        let clean = code.replace(['\r', '\n'], "").trim().to_string();
        if clean.is_empty() {
            return Err("Authorization code is empty".to_string());
        }
        let mut rt = self.inner.lock().await;
        let Some(stdin) = rt.stdin.as_mut() else {
            return Err("No active Agy OAuth session".to_string());
        };
        stdin
            .write_all(format!("{clean}\n").as_bytes())
            .await
            .map_err(|e| format!("Write failed: {e}"))?;
        stdin.flush().await.map_err(|e| e.to_string())?;
        rt.state.verifying = true;
        rt.state.status_message = "Verifying authorization code...".to_string();
        rt.state.error = None;
        Ok(())
    }

    pub async fn cancel(&self) {
        let mut rt = self.inner.lock().await;
        rt.stdin = None;
        if let Some(mut c) = rt.child.take() {
            let _ = c.kill().await;
            let _ = c.wait().await;
        }
        rt.state = AgyOAuthState::default();
    }
}

// ---------------------------------------------------------------------------
// Agy Headless Streaming Execution (`agy --output-format stream-json`)
// ---------------------------------------------------------------------------

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct MappedExternalSession {
    pub external_id: String,
    #[serde(default)]
    pub last_synced_msg_count: usize,
}

#[derive(Debug, Clone, Deserialize)]
#[serde(untagged)]
enum StoredSessionEntry {
    Legacy(String),
    Full(MappedExternalSession),
}

fn agy_sessions_file(paths: &DaemonPaths) -> PathBuf {
    paths.data_dir.join("agy_sessions.json")
}

fn read_agy_session_map(paths: &DaemonPaths) -> HashMap<String, MappedExternalSession> {
    let Ok(raw) = fs::read_to_string(agy_sessions_file(paths)) else {
        return HashMap::new();
    };
    let Ok(raw_map) = serde_json::from_str::<HashMap<String, StoredSessionEntry>>(&raw) else {
        return HashMap::new();
    };
    raw_map
        .into_iter()
        .filter_map(|(k, v)| match v {
            StoredSessionEntry::Legacy(id) if !id.trim().is_empty() => Some((
                k,
                MappedExternalSession {
                    external_id: id,
                    last_synced_msg_count: 0,
                },
            )),
            StoredSessionEntry::Full(entry) if !entry.external_id.trim().is_empty() => {
                Some((k, entry))
            }
            _ => None,
        })
        .collect()
}

pub fn load_mapped_agy_session(paths: &DaemonPaths, local_sid: &str) -> Option<MappedExternalSession> {
    read_agy_session_map(paths).remove(local_sid)
}

pub fn save_mapped_agy_session(
    paths: &DaemonPaths,
    local_sid: &str,
    conv_id: &str,
    last_synced_msg_count: usize,
) {
    let _ = paths.ensure_dirs();
    let mut map = read_agy_session_map(paths);
    map.insert(
        local_sid.to_string(),
        MappedExternalSession {
            external_id: conv_id.to_string(),
            last_synced_msg_count,
        },
    );
    if let Ok(json) = serde_json::to_string_pretty(&map) {
        let _ = atomic_write(&agy_sessions_file(paths), json.as_bytes(), 0o600);
    }
}

pub fn update_mapped_agy_sync_count(paths: &DaemonPaths, local_sid: &str, count: usize) {
    let mut map = read_agy_session_map(paths);
    if let Some(entry) = map.get_mut(local_sid) {
        entry.last_synced_msg_count = count;
        if let Ok(json) = serde_json::to_string_pretty(&map) {
            let _ = atomic_write(&agy_sessions_file(paths), json.as_bytes(), 0o600);
        }
    }
}

fn load_mapped_agy_conv(paths: &DaemonPaths, local_sid: &str) -> Option<String> {
    load_mapped_agy_session(paths, local_sid).map(|e| e.external_id)
}

fn save_mapped_agy_conv(paths: &DaemonPaths, local_sid: &str, conv_id: &str) {
    let prev = load_mapped_agy_session(paths, local_sid)
        .map(|e| e.last_synced_msg_count)
        .unwrap_or(0);
    save_mapped_agy_session(paths, local_sid, conv_id, prev);
}

pub fn forget_mapped_agy_conv(paths: &DaemonPaths, local_sid: &str) -> Option<String> {
    let mut map = read_agy_session_map(paths);
    let removed = map.remove(local_sid);
    if removed.is_some() {
        if let Ok(json) = serde_json::to_string_pretty(&map) {
            let _ = atomic_write(&agy_sessions_file(paths), json.as_bytes(), 0o600);
        }
    }
    removed.map(|e| e.external_id)
}

pub fn spawn_clean_agy_conversation(paths: DaemonPaths, conv_id: String) {
    if conv_id.trim().is_empty() {
        return;
    }
    tokio::spawn(async move {
        let Some(bin) = find_agy_binary(&paths) else {
            return;
        };
        let mut cmd = Command::new(bin);
        cmd.args(["conversations", "clean", "-y", "--", &conv_id])
            .stdin(Stdio::null())
            .stdout(Stdio::null())
            .stderr(Stdio::null());
        configure_agy_cmd(&mut cmd, &paths.home_dir);
        let _ = cmd.status().await;
    });
}

#[derive(Debug, Clone, Default)]
pub struct AgyTurnOutcome {
    pub text: String,
    pub thought: String,
    pub input_tokens: u64,
    pub output_tokens: u64,
    pub cache_read_tokens: u64,
    pub duration_ms: u64,
    pub first_token_ms: u64,
}

#[derive(Debug, Clone)]
pub enum AgyStreamChunk {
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

pub async fn run_agy_turn<F>(
    paths: &DaemonPaths,
    local_session_id: &str,
    cwd: &Path,
    model_ref: &str,
    thinking_level: &str,
    mode: &str,
    prompt_text: &str,
    auto_approve: bool,
    mut cancel_rx: tokio::sync::watch::Receiver<bool>,
    mut on_chunk: F,
) -> Result<AgyTurnOutcome, String>
where
    F: FnMut(AgyStreamChunk) + Send,
{
    let bin = find_agy_binary(paths)
        .ok_or_else(|| "Antigravity CLI (agy) is not installed in this container".to_string())?;
    if !has_agy_token(&agy_live_auth_dir(paths)) {
        return Err("No signed-in Agy account. Sign in under Settings -> Models & Providers -> Agy Account.".to_string());
    }

    let resolved_model = resolve_agy_raw_model_id(paths, model_ref, thinking_level);
    let started = std::time::Instant::now();
    let mut first_token_ms: Option<u64> = None;
    let mut outcome = AgyTurnOutcome::default();
    let mut emitted_text = false;

    let mut cmd = Command::new(&bin);
    cmd.arg("--output-format")
        .arg("stream-json")
        .arg("--model")
        .arg(&resolved_model);

    if matches!(thinking_level, "low" | "medium" | "high" | "xhigh" | "max") {
        cmd.arg("--effort").arg(thinking_level);
    }
    if mode == "plan" {
        cmd.arg("--mode").arg("plan");
    } else if auto_approve {
        cmd.arg("--dangerously-skip-permissions");
    }
    if let Some(conv_id) = load_mapped_agy_conv(paths, local_session_id) {
        cmd.arg("--conversation").arg(conv_id);
    }
    cmd.arg(format!("-p={prompt_text}"));

    if cwd.is_dir() {
        cmd.current_dir(cwd);
    }
    cmd.stdin(Stdio::null())
        .stdout(Stdio::piped())
        .stderr(Stdio::piped());
    configure_agy_cmd(&mut cmd, &paths.home_dir);

    let mut child = cmd
        .spawn()
        .map_err(|e| format!("Failed launching agy: {e}"))?;

    let stdout = child.stdout.take().ok_or("Missing stdout pipe")?;
    let stderr = child.stderr.take();
    let stderr_task = tokio::spawn(async move {
        let mut buf = String::new();
        if let Some(mut err_pipe) = stderr {
            let _ = err_pipe.read_to_string(&mut buf).await;
        }
        buf
    });

    let mut lines = BufReader::new(stdout).lines();
    let mut last_err = String::new();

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
                if trimmed.is_empty() || !trimmed.starts_with('{') {
                    continue;
                }
                let Ok(val) = serde_json::from_str::<Value>(trimmed) else {
                    continue;
                };
                if let Some(cid) = val
                    .get("conversation_id")
                    .and_then(Value::as_str)
                    .or_else(|| {
                        val.get("step_update")
                            .and_then(|s| s.get("conversation_id"))
                            .and_then(Value::as_str)
                    })
                    .or_else(|| {
                        val.get("result")
                            .and_then(|r| r.get("conversation_id"))
                            .and_then(Value::as_str)
                    })
                {
                    if !cid.trim().is_empty() {
                        save_mapped_agy_conv(paths, local_session_id, cid);
                    }
                }

                let evt = val.get("event").and_then(Value::as_str).unwrap_or("");
                match evt {
                    "step_update" => {
                        let Some(su) = val.get("step_update") else {
                            continue;
                        };
                        let stype = su.get("step_type").and_then(Value::as_str).unwrap_or("");
                        let state_str = su.get("state").and_then(Value::as_str).unwrap_or("");
                        let step_idx = su.get("step_index").and_then(Value::as_u64).unwrap_or(0);

                        if let Some(td) = su
                            .get("thinking_delta")
                            .or_else(|| su.get("thought_delta"))
                            .and_then(Value::as_str)
                        {
                            if !td.is_empty() {
                                if first_token_ms.is_none() {
                                    first_token_ms = Some(started.elapsed().as_millis() as u64);
                                }
                                outcome.thought.push_str(td);
                                on_chunk(AgyStreamChunk::Thought(td.to_string()));
                            }
                        }

                        if let Some(txt) = su.get("text_delta").and_then(Value::as_str) {
                            if !txt.is_empty() {
                                if first_token_ms.is_none() {
                                    first_token_ms = Some(started.elapsed().as_millis() as u64);
                                }
                                emitted_text = true;
                                outcome.text.push_str(txt);
                                on_chunk(AgyStreamChunk::Text(txt.to_string()));
                            }
                        }

                        if stype == "tool" {
                            let tname = su
                                .get("tool_name")
                                .and_then(Value::as_str)
                                .or_else(|| su.get("tool_info").and_then(|i| i.get("name")).and_then(Value::as_str))
                                .unwrap_or("tool")
                                .to_string();
                            let raw_in = su
                                .get("tool_info")
                                .and_then(|i| i.get("parameters"))
                                .map(|v| serde_json::to_string_pretty(v).unwrap_or_default())
                                .unwrap_or_default();
                            let raw_out = su
                                .get("tool_info")
                                .and_then(|i| i.get("output"))
                                .and_then(Value::as_str)
                                .unwrap_or("")
                                .to_string();
                            let status = if state_str.eq_ignore_ascii_case("DONE") {
                                "completed"
                            } else if state_str.eq_ignore_ascii_case("ERROR")
                                || state_str.eq_ignore_ascii_case("FAILED")
                            {
                                "error"
                            } else {
                                "in_progress"
                            };
                            on_chunk(AgyStreamChunk::Tool {
                                id: format!("agy-step-{step_idx}"),
                                name: tname.clone(),
                                title: tname,
                                status: status.to_string(),
                                raw_input: raw_in,
                                raw_output: raw_out,
                            });
                        }
                    }
                    "result" => {
                        if let Some(res) = val.get("result") {
                            if let Some(u) = res.get("usage") {
                                outcome.input_tokens = u.get("input_tokens").and_then(Value::as_u64).unwrap_or(0);
                                outcome.output_tokens = u.get("output_tokens").and_then(Value::as_u64).unwrap_or(0);
                                outcome.cache_read_tokens = u.get("cache_read_tokens").and_then(Value::as_u64).unwrap_or(0);
                            }
                            let st = res.get("status").and_then(Value::as_str).unwrap_or("");
                            if !st.eq_ignore_ascii_case("SUCCESS") && !st.is_empty() {
                                last_err = res
                                    .get("error")
                                    .and_then(Value::as_str)
                                    .unwrap_or("Agy request failed")
                                    .to_string();
                            } else if !emitted_text {
                                if let Some(resp) = res.get("response").and_then(Value::as_str) {
                                    if !resp.is_empty() {
                                        emitted_text = true;
                                        outcome.text.push_str(resp);
                                        on_chunk(AgyStreamChunk::Text(resp.to_string()));
                                    }
                                }
                            }
                        }
                    }
                    "error" => {
                        last_err = val
                            .get("error")
                            .and_then(Value::as_str)
                            .or_else(|| val.get("message").and_then(Value::as_str))
                            .unwrap_or("Agy stream error")
                            .to_string();
                    }
                    _ => {}
                }
            }
            Ok(None) => break,
            Err(e) => {
                last_err = format!("Agy stream read error: {e}");
                break;
            }
        }
    }

    let status = child.wait().await.ok();
    let stderr_text = stderr_task.await.unwrap_or_default();
    if (status.is_some_and(|s| s.success()) || emitted_text) && last_err.is_empty() {
        outcome.duration_ms = started.elapsed().as_millis() as u64;
        outcome.first_token_ms = first_token_ms.unwrap_or(outcome.duration_ms);
        return Ok(outcome);
    }

    if last_err.is_empty() {
        let clean = stderr_text.trim();
        last_err = if clean.is_empty() {
            "Agy request failed".to_string()
        } else {
            clean.chars().take(360).collect()
        };
    }
    Err(last_err)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn parses_agy_models_and_groups_effort_variants() {
        let raw = "\
gemini-4-neon-high            Gemini Neon (High)
gemini-4-neon-xhigh           Gemini Neon (XHigh)
gemini-4-neon-medium          Gemini Neon (Medium)
gemini-4-neon-low             Gemini Neon (Low)
gemini-4-carbon-medium        Gemini Carbon (Medium)
gemini-4-carbon-high          Gemini Carbon (High)
gemini-4-carbon-low           Gemini Carbon (Low)
gemini-pro-orchestrator-neon  Orchestrator (Neon)
claude-opus-5-5-low           Claude Opus 5.5 (Low)
claude-opus-5-5-medium        Claude Opus 5.5 (Medium)
claude-opus-5-5-high          Claude Opus 5.5 (High)
";
        let models = parse_agy_models_output(raw);
        let neon = models.iter().find(|m| m.id == "gemini-4-neon").unwrap();
        assert_eq!(neon.name, "Gemini Neon");
        assert_eq!(neon.efforts, vec!["low", "medium", "high", "xhigh"]);
        assert_eq!(neon.variant_map.get("xhigh").map(String::as_str), Some("gemini-4-neon-xhigh"));

        let carbon = models.iter().find(|m| m.id == "gemini-4-carbon").unwrap();
        assert_eq!(carbon.efforts, vec!["low", "medium", "high"]);

        let orch = models.iter().find(|m| m.id == "gemini-pro-orchestrator-neon").unwrap();
        assert!(orch.efforts.is_empty());
    }

    #[test]
    fn agy_vault_export_and_import_roundtrip() {
        let dir1 = std::env::temp_dir().join(format!("sevensinscode-agy1-{}", uuid::Uuid::new_v4()));
        let dir2 = std::env::temp_dir().join(format!("sevensinscode-agy2-{}", uuid::Uuid::new_v4()));
        let p1 = DaemonPaths::for_test(&dir1);
        let p2 = DaemonPaths::for_test(&dir2);
        p1.ensure_dirs().unwrap();
        p2.ensure_dirs().unwrap();

        atomic_write(&agy_profile_auth_dir(&p1, "1").join(AGY_TOKEN_FILE), b"tok-1", 0o600).unwrap();
        atomic_write(&agy_profile_auth_dir(&p1, "2").join(AGY_TOKEN_FILE), b"tok-2", 0o600).unwrap();
        let mut st1 = AgyStateFile::default();
        st1.active_profile_id = Some("1".to_string());
        st1.profile_emails.insert("1".to_string(), "one@example.com".to_string());
        st1.profile_emails.insert("2".to_string(), "two@example.com".to_string());
        save_agy_state(&p1, &st1);

        let (zip_bytes, count) = export_agy_vault_zip(&p1).unwrap();
        assert_eq!(count, 2);

        let imported = import_agy_vault_zip(&p2, &zip_bytes).unwrap();
        assert_eq!(imported, 2);
        let accounts = list_signed_in_accounts(&p2);
        assert_eq!(accounts.len(), 2);
        assert_eq!(accounts[0].email, "one@example.com");
        assert!(accounts[0].active);
        assert_eq!(accounts[1].email, "two@example.com");

        let _ = fs::remove_dir_all(&dir1);
        let _ = fs::remove_dir_all(&dir2);
    }

    #[test]
    fn extracts_only_standalone_agy_binary_and_normalizes_version() {
        use flate2::write::GzEncoder;
        use flate2::Compression;

        assert_eq!(normalize_version_str("v1.6.7\n").as_deref(), Some("1.6.7"));
        assert_eq!(normalize_version_str("agy version 1.6.6").as_deref(), Some("1.6.6"));

        let dir = std::env::temp_dir().join(format!("sevensinscode-agy-bin-{}", uuid::Uuid::new_v4()));
        fs::create_dir_all(&dir).unwrap();
        let tgz = dir.join("release.tar.gz");
        {
            let file = File::create(&tgz).unwrap();
            let enc = GzEncoder::new(file, Compression::fast());
            let mut builder = tar::Builder::new(enc);

            let extra = b"ignore me";
            let mut h1 = tar::Header::new_gnu();
            h1.set_size(extra.len() as u64);
            h1.set_mode(0o644);
            h1.set_cksum();
            builder.append_data(&mut h1, "README.txt", &extra[..]).unwrap();

            let bin = b"#!/bin/sh\necho 1.6.7\n";
            let mut h2 = tar::Header::new_gnu();
            h2.set_size(bin.len() as u64);
            h2.set_mode(0o755);
            h2.set_cksum();
            builder.append_data(&mut h2, "antigravity", &bin[..]).unwrap();
            builder.finish().unwrap();
        }

        let dest = dir.join("out/agy");
        assert!(extract_agy_binary_from_tgz(&tgz, &dest).unwrap());
        assert!(dest.is_file());
        assert!(!dir.join("out/README.txt").exists());
        let mode = fs::metadata(&dest).unwrap().permissions().mode();
        assert_eq!(mode & 0o111, 0o111);

        let _ = fs::remove_dir_all(&dir);
    }
}
