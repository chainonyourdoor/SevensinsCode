//! Reusable Agent Client Protocol (ACP) JSON-RPC stdio client.
//!
//! Single source of truth for any external CLI agent that speaks ACP over stdio
//! (currently OpenCode Infinite via `opencode acp`). Provides:
//! - Persistent child process lifecycle & clean `session/cancel` / reset
//! - Full streaming (`agent_thought_chunk`, `agent_message_chunk`, `tool_call`,
//!   `tool_call_update`, `plan`, `usage_update`)
//! - Live interactive permission gating (`session/request_permission`) backed by
//!   the engine's shared `should_ask_permission` + `command_risk` classification,
//!   re-reading the session's live permission mode & `auto_approve` on every call
//! - Multimodal prompt blocks (inline images + file previews) and shared MCP servers.

use crate::config::DaemonPaths;
use crate::ecosystem::acp_mcp_servers_json;
use crate::engine::db::EngineDb;
use crate::engine::runner::{should_ask_permission, PermissionMode};
use crate::engine::tools::shell::{is_destructive_command, is_readonly_command};
use crate::engine::tools::ToolRisk;
use crate::types::{AttachmentRef, PermissionOption, PlanEntry};
use base64::Engine;
use serde_json::{json, Value};
use std::collections::{HashMap, HashSet};
use std::fs;
use std::path::{Path, PathBuf};
use std::process::Stdio;
use std::sync::{Arc, Mutex as StdMutex};
use std::time::{Duration, Instant};
use tokio::io::{AsyncBufReadExt, AsyncWriteExt, BufReader};
use tokio::process::{Child, ChildStdin, Command};
use tokio::sync::{mpsc, oneshot, watch, Mutex};

/// Launch specification for spawning an ACP-compatible stdio agent process.
#[derive(Debug, Clone)]
pub struct AcpLaunchSpec {
    pub label: String,
    pub binary: PathBuf,
    pub args: Vec<String>,
    pub env: Vec<(String, String)>,
}

/// Optional per-turn configuration applied right after `session/new` or `session/load`.
#[derive(Debug, Clone, Default)]
pub struct AcpTurnConfig {
    /// Applied via `session/set_config_option` (`configId = "model"`) with `session/set_model` fallback.
    pub model_id: Option<String>,
    /// Applied via `session/set_mode` (e.g. `"plan"` / `"build"`) with `session/set_config_option` fallback.
    pub mode_id: Option<String>,
    /// Optional reasoning effort / thought level (`configId = "reasoning_effort"` or `"thought_level"`).
    pub thought_level: Option<String>,
}

#[derive(Debug, Clone, Default)]
pub struct AcpTurnOutcome {
    pub external_session_id: String,
    pub text: String,
    pub thought: String,
    pub input_tokens: u64,
    pub output_tokens: u64,
    pub cache_read_tokens: u64,
    pub duration_ms: u64,
    pub first_token_ms: u64,
}

#[derive(Debug, Clone)]
pub enum AcpEvent {
    Thought(String),
    Text(String),
    Tool {
        id: String,
        name: String,
        title: String,
        status: String,
        kind: String,
        raw_input: String,
        raw_output: String,
    },
    Plan(Vec<PlanEntry>),
    Usage {
        used: u64,
        size: u64,
    },
    PermissionRequest {
        rpc_id: Value,
        rpc_id_str: String,
        title: String,
        name: String,
        detail: String,
        options: Vec<PermissionOption>,
    },
}

/// External ACP tool inputs vary by runtime, so scan every string recursively for destructive commands.
fn any_destructive_string(value: &Value) -> bool {
    match value {
        Value::String(s) => is_destructive_command(s),
        Value::Array(items) => items.iter().any(any_destructive_string),
        Value::Object(map) => map.values().any(any_destructive_string),
        _ => false,
    }
}

fn extract_command_string(raw_input: Option<&Value>, title: &str) -> Option<String> {
    if let Some(v) = raw_input {
        if let Some(s) = v.as_str() {
            if !s.trim().is_empty() {
                return Some(s.to_string());
            }
        }
        if let Some(obj) = v.as_object() {
            for key in ["CommandLine", "command", "cmd", "script"] {
                if let Some(s) = obj.get(key).and_then(Value::as_str) {
                    if !s.trim().is_empty() {
                        return Some(s.to_string());
                    }
                }
            }
        }
    }
    if !title.trim().is_empty() {
        Some(title.to_string())
    } else {
        None
    }
}

/// Maps ACP tool names/kinds/titles into the engine's unified `ToolRisk` taxonomy.
pub(crate) fn classify_acp_tool_risk(
    name: &str,
    title: &str,
    raw_input: Option<&Value>,
) -> ToolRisk {
    let lower = name.trim().to_ascii_lowercase();
    if lower == "delete"
        || lower.contains("delete")
        || is_destructive_command(title)
        || raw_input.is_some_and(any_destructive_string)
    {
        return ToolRisk::Destructive;
    }
    if matches!(
        lower.as_str(),
        "read"
            | "read_file"
            | "view_file"
            | "search"
            | "grep"
            | "grep_search"
            | "glob"
            | "find"
            | "find_files"
            | "list"
            | "list_dir"
            | "list_directory"
            | "fetch"
            | "webfetch"
            | "web_search"
            | "web_fetch"
            | "think"
            | "todoread"
            | "todowrite"
            | "question"
    ) {
        return ToolRisk::ReadOnly;
    }
    if matches!(
        lower.as_str(),
        "edit"
            | "write"
            | "write_file"
            | "edit_file"
            | "multi_edit"
            | "patch"
            | "patch_file"
            | "apply_patch"
            | "create"
            | "create_file"
            | "move"
    ) {
        return ToolRisk::WorkspaceWrite;
    }
    if matches!(
        lower.as_str(),
        "execute" | "shell" | "bash" | "run_command" | "terminal"
    ) {
        if let Some(cmd) = extract_command_string(raw_input, title) {
            if is_readonly_command(&cmd) {
                return ToolRisk::ReadOnly;
            }
        }
    }
    ToolRisk::Shell
}

fn is_reject_option(opt: &PermissionOption) -> bool {
    let k = opt.kind.to_ascii_lowercase();
    let id = opt.option_id.to_ascii_lowercase();
    let n = opt.name.to_ascii_lowercase();
    for s in [&k, &id, &n] {
        if s.contains("reject")
            || s.contains("deny")
            || s.contains("cancel")
            || s.contains("abort")
            || s.contains("disallow")
            || s.contains("refuse")
        {
            return true;
        }
    }
    false
}

fn is_allow_like(opt: &PermissionOption) -> bool {
    if is_reject_option(opt) {
        return false;
    }
    let k = opt.kind.to_ascii_lowercase();
    let id = opt.option_id.to_ascii_lowercase();
    let n = opt.name.to_ascii_lowercase();
    for s in [&k, &id, &n] {
        if s.contains("allow")
            || s.contains("approve")
            || s.contains("proceed")
            || s.contains("accept")
            || s == "yes"
            || s.starts_with("yes_")
        {
            return true;
        }
    }
    false
}

/// Picks the safest allow option for auto-approval. Prefers one-off grants (`allow_once`)
/// so a single auto-approved call never permanently silences future destructive prompts.
/// "Always allow" is remembered by the engine only. Passing it on would let the
/// external agent stop asking even after the user picks a stricter mode.
pub(crate) fn once_only(options: &[PermissionOption], chosen: String) -> String {
    let picked_grant = options
        .iter()
        .any(|o| o.option_id == chosen && !is_reject_option(o));
    match pick_allow_option(options, false) {
        Some(once) if picked_grant => once.option_id.clone(),
        _ => chosen,
    }
}

pub(crate) fn pick_allow_option(
    options: &[PermissionOption],
    full_access: bool,
) -> Option<&PermissionOption> {
    let is_once = |o: &&PermissionOption| {
        if is_reject_option(o) {
            return false;
        }
        let k = o.kind.to_ascii_lowercase();
        let id = o.option_id.to_ascii_lowercase();
        let n = o.name.to_ascii_lowercase();
        k == "allow_once"
            || id == "allow_once"
            || (is_allow_like(o) && (k.contains("once") || id.contains("once") || n.contains("once")))
    };
    options
        .iter()
        .find(is_once)
        .or_else(|| options.iter().find(|o| is_allow_like(o)))
        .or_else(|| {
            if full_access {
                options.iter().find(|o| !is_reject_option(o))
            } else {
                None
            }
        })
}

struct ExtractedConfigState {
    ids: HashSet<String>,
    model: Option<String>,
    mode: Option<String>,
    effort: Option<String>,
}

fn extract_config_option_state(val: &Value) -> ExtractedConfigState {
    let mut state = ExtractedConfigState {
        ids: HashSet::new(),
        model: val
            .get("models")
            .and_then(|m| m.get("currentModelId"))
            .and_then(Value::as_str)
            .filter(|s| !s.trim().is_empty())
            .map(String::from),
        mode: val
            .get("modes")
            .and_then(|m| m.get("currentModeId"))
            .and_then(Value::as_str)
            .filter(|s| !s.trim().is_empty())
            .map(String::from),
        effort: None,
    };
    let Some(arr) = val.get("configOptions").and_then(Value::as_array) else {
        return state;
    };
    for item in arr {
        let Some(id) = item.get("id").and_then(Value::as_str).filter(|s| !s.is_empty()) else {
            continue;
        };
        state.ids.insert(id.to_string());
        let cur = item
            .get("currentValue")
            .and_then(Value::as_str)
            .filter(|s| !s.trim().is_empty())
            .map(String::from);
        if cur.is_none() {
            continue;
        }
        match id {
            "model" => state.model = cur,
            "mode" => state.mode = cur,
            "thought_level" | "reasoning_effort" | "variant" => state.effort = cur,
            _ => {}
        }
    }
    state
}

struct AcpProc {
    generation: u64,
    label: String,
    child: Child,
    stdin: Arc<Mutex<ChildStdin>>,
    loaded_sessions: HashSet<String>,
    /// Last applied `(model_id, mode_id, thought_level)` per external session ID
    /// so unchanged turns skip redundant `set_config_option` / `set_mode` RPCs.
    applied_config: HashMap<String, (Option<String>, Option<String>, Option<String>)>,
    /// Config option IDs advertised by the ACP runtime for each external session ID.
    session_config_ids: HashMap<String, HashSet<String>>,
    /// Hash of the last `<sevensinscode_shared_context>` envelope delivered per external session ID
    /// so unchanged profile/memory/rules blocks aren't re-sent on every warm follow-up turn.
    sent_context_hash: HashMap<String, u64>,
}

struct ActiveTurnSink {
    local_session_id: String,
    external_session_id: String,
    db: Arc<EngineDb>,
    fallback_perm_mode: PermissionMode,
    auto_approve: Arc<StdMutex<bool>>,
    tx: mpsc::UnboundedSender<AcpEvent>,
}

#[derive(Default)]
struct AcpInner {
    generation: u64,
    next_id: u64,
    proc: Option<AcpProc>,
    pending_rpc: HashMap<u64, oneshot::Sender<Result<Value, String>>>,
    active_turn: Option<ActiveTurnSink>,
}

pub struct AcpClient {
    paths: DaemonPaths,
    inner: Arc<Mutex<AcpInner>>,
    turn_lock: Arc<Mutex<()>>,
}

impl AcpClient {
    pub fn new(paths: DaemonPaths) -> Arc<Self> {
        Arc::new(Self {
            paths,
            inner: Arc::new(Mutex::new(AcpInner::default())),
            turn_lock: Arc::new(Mutex::new(())),
        })
    }

    pub async fn reset(&self) {
        let old_child = {
            let mut inner = self.inner.lock().await;
            inner.generation = inner.generation.wrapping_add(1);
            let waiters = std::mem::take(&mut inner.pending_rpc);
            for (_, tx) in waiters {
                let _ = tx.send(Err("ACP process reset".to_string()));
            }
            inner.active_turn = None;
            inner.proc.take().map(|p| p.child)
        };
        if let Some(mut child) = old_child {
            let _ = child.kill().await;
            let _ = tokio::time::timeout(Duration::from_secs(2), child.wait()).await;
        }
    }

    async fn write_line_to_stdin(
        stdin: &Arc<Mutex<ChildStdin>>,
        payload: &Value,
    ) -> Result<(), String> {
        let mut line = serde_json::to_string(payload).map_err(|e| e.to_string())?;
        line.push('\n');
        let mut guard = stdin.lock().await;
        guard
            .write_all(line.as_bytes())
            .await
            .map_err(|e| format!("Failed writing to ACP stdin: {e}"))?;
        guard
            .flush()
            .await
            .map_err(|e| format!("Failed flushing ACP stdin: {e}"))
    }

    async fn write_json_line(&self, payload: &Value) -> Result<(), String> {
        let stdin = {
            let inner = self.inner.lock().await;
            inner
                .proc
                .as_ref()
                .map(|p| Arc::clone(&p.stdin))
                .ok_or_else(|| "ACP process is not running".to_string())?
        };
        Self::write_line_to_stdin(&stdin, payload).await
    }

    async fn send_rpc(
        &self,
        method: &str,
        params: Value,
        timeout: Duration,
    ) -> Result<Value, String> {
        let (id, rx, stdin, label) = {
            let mut inner = self.inner.lock().await;
            let proc = inner
                .proc
                .as_ref()
                .ok_or_else(|| "ACP process is not running".to_string())?;
            let stdin = Arc::clone(&proc.stdin);
            let label = proc.label.clone();
            inner.next_id = inner.next_id.wrapping_add(1);
            let id = inner.next_id;
            let (tx, rx) = oneshot::channel();
            inner.pending_rpc.insert(id, tx);
            (id, rx, stdin, label)
        };

        let req = json!({
            "jsonrpc": "2.0",
            "id": id,
            "method": method,
            "params": params
        });
        if let Err(e) = Self::write_line_to_stdin(&stdin, &req).await {
            let mut inner = self.inner.lock().await;
            inner.pending_rpc.remove(&id);
            return Err(e);
        }

        match tokio::time::timeout(timeout, rx).await {
            Ok(Ok(res)) => res,
            Ok(Err(_)) => Err(format!("{label} ACP channel closed")),
            Err(_) => {
                let mut inner = self.inner.lock().await;
                inner.pending_rpc.remove(&id);
                Err(format!("{label} ACP request '{method}' timed out"))
            }
        }
    }

    /// Opportunistically spawns and initializes the persistent ACP process in the background
    /// without blocking any active user turn.
    pub async fn prewarm(self: &Arc<Self>, spec: &AcpLaunchSpec, cwd: &Path) {
        let Ok(_guard) = self.turn_lock.try_lock() else {
            return;
        };
        let _ = self.ensure_started(spec, cwd).await;
    }

    /// True when the ACP process is currently alive, has `ext_sid` loaded, and already received
    /// an identical shared-context hash in this live session.
    pub async fn context_already_sent(&self, ext_sid: &str, hash: u64) -> bool {
        let inner = self.inner.lock().await;
        let Some(ref p) = inner.proc else {
            return false;
        };
        p.loaded_sessions.contains(ext_sid) && p.sent_context_hash.get(ext_sid) == Some(&hash)
    }

    /// Records that `ext_sid` has received the shared-context envelope with `hash`.
    pub async fn mark_context_sent(&self, ext_sid: &str, hash: u64) {
        let mut inner = self.inner.lock().await;
        if let Some(ref mut p) = inner.proc {
            p.sent_context_hash.insert(ext_sid.to_string(), hash);
        }
    }

    pub async fn respond_permission(&self, rpc_id: Value, option_id: &str) -> Result<(), String> {
        let outcome = if option_id == "reject" || option_id == "cancel" {
            json!({ "outcome": "cancelled" })
        } else {
            json!({
                "outcome": "selected",
                "optionId": option_id
            })
        };
        self.write_json_line(&json!({
            "jsonrpc": "2.0",
            "id": rpc_id,
            "result": { "outcome": outcome }
        }))
        .await
    }

    async fn ensure_started(
        self: &Arc<Self>,
        spec: &AcpLaunchSpec,
        cwd: &Path,
    ) -> Result<(), String> {
        let alive = {
            let mut inner = self.inner.lock().await;
            if let Some(ref mut proc) = inner.proc {
                match proc.child.try_wait() {
                    Ok(None) => true,
                    _ => {
                        inner.proc = None;
                        false
                    }
                }
            } else {
                false
            }
        };
        if alive {
            return Ok(());
        }

        let effective_cwd = if cwd.is_dir() {
            cwd.to_path_buf()
        } else {
            self.paths.default_workspace()
        };

        let mut cmd = Command::new(&spec.binary);
        cmd.args(&spec.args)
            .current_dir(&effective_cwd)
            .stdin(Stdio::piped())
            .stdout(Stdio::piped())
            .stderr(Stdio::null());
        for (k, v) in &spec.env {
            cmd.env(k, v);
        }

        let mut child = cmd
            .spawn()
            .map_err(|e| format!("Failed spawning {} ACP: {e}", spec.label))?;
        let stdin = child
            .stdin
            .take()
            .ok_or_else(|| format!("Missing {} ACP stdin", spec.label))?;
        let stdout = child
            .stdout
            .take()
            .ok_or_else(|| format!("Missing {} ACP stdout", spec.label))?;
        let stdin_arc = Arc::new(Mutex::new(stdin));

        let gen_id = {
            let mut inner = self.inner.lock().await;
            inner.generation = inner.generation.wrapping_add(1);
            let g = inner.generation;
            inner.proc = Some(AcpProc {
                generation: g,
                label: spec.label.clone(),
                child,
                stdin: stdin_arc,
                loaded_sessions: HashSet::new(),
                applied_config: HashMap::new(),
                session_config_ids: HashMap::new(),
                sent_context_hash: HashMap::new(),
            });
            g
        };

        let client_reader = Arc::clone(self);
        let label_exit = spec.label.clone();
        tokio::spawn(async move {
            let mut lines = BufReader::new(stdout).lines();
            while let Ok(Some(line)) = lines.next_line().await {
                let trimmed = line.trim();
                if trimmed.is_empty() {
                    continue;
                }
                if let Ok(val) = serde_json::from_str::<Value>(trimmed) {
                    client_reader.handle_incoming(gen_id, val).await;
                }
            }
            let mut inner = client_reader.inner.lock().await;
            if inner.proc.as_ref().is_some_and(|p| p.generation == gen_id) {
                inner.proc = None;
                let waiters = std::mem::take(&mut inner.pending_rpc);
                for (_, tx) in waiters {
                    let _ = tx.send(Err(format!("{label_exit} ACP process exited")));
                }
            }
        });

        let init_res = self
            .send_rpc(
                "initialize",
                json!({
                    "protocolVersion": 1,
                    "clientCapabilities": {},
                    "clientInfo": {
                        "name": "sevensinscode",
                        "version": crate::config::DAEMON_VERSION
                    }
                }),
                Duration::from_secs(30),
            )
            .await;

        if let Err(e) = init_res {
            self.reset().await;
            return Err(format!("{} ACP initialize failed: {e}", spec.label));
        }
        Ok(())
    }

    async fn handle_incoming(self: &Arc<Self>, gen_id: u64, val: Value) {
        let has_id = val.get("id").is_some() && !val["id"].is_null();
        let method = val.get("method").and_then(Value::as_str).map(String::from);

        // Response to one of our outgoing RPCs
        if has_id && method.is_none() {
            if let Some(id_num) = val.get("id").and_then(Value::as_u64) {
                let waiter = {
                    let mut inner = self.inner.lock().await;
                    if inner.proc.as_ref().is_none_or(|p| p.generation != gen_id) {
                        return;
                    }
                    inner.pending_rpc.remove(&id_num)
                };
                if let Some(tx) = waiter {
                    if let Some(err) = val.get("error") {
                        let base_msg = err
                            .get("message")
                            .and_then(Value::as_str)
                            .unwrap_or("ACP error");
                        let data_detail = err
                            .get("data")
                            .map(|d| match d {
                                Value::String(s) => s.clone(),
                                Value::Object(map) => map
                                    .get("message")
                                    .or_else(|| map.get("details"))
                                    .and_then(Value::as_str)
                                    .map(String::from)
                                    .unwrap_or_else(|| serde_json::to_string(d).unwrap_or_default()),
                                other => serde_json::to_string(other).unwrap_or_default(),
                            })
                            .unwrap_or_default();
                        let msg = if !data_detail.is_empty() && !base_msg.contains(&data_detail) {
                            format!("{base_msg}: {data_detail}")
                        } else {
                            base_msg.to_string()
                        };
                        let _ = tx.send(Err(msg));
                    } else {
                        let _ = tx.send(Ok(val.get("result").cloned().unwrap_or(Value::Null)));
                    }
                }
            }
            return;
        }

        // Incoming RPC request from ACP server (e.g. `session/request_permission`)
        if has_id && method.is_some() {
            let rpc_id = val.get("id").cloned().unwrap_or(Value::Null);
            if method.as_deref() == Some("session/request_permission") {
                self.handle_permission_request(
                    rpc_id,
                    val.get("params").cloned().unwrap_or(Value::Null),
                )
                .await;
            } else {
                let _ = self
                    .write_json_line(&json!({
                        "jsonrpc": "2.0",
                        "id": rpc_id,
                        "error": { "code": -32601, "message": "Method not supported" }
                    }))
                    .await;
            }
            return;
        }

        // Notification: `session/update`
        if method.as_deref() == Some("session/update") {
            let Some(params) = val.get("params") else {
                return;
            };
            let Some(update) = params.get("update") else {
                return;
            };
            let sid = params.get("sessionId").and_then(Value::as_str);
            self.dispatch_session_update(sid, update).await;
        }
    }

    async fn handle_permission_request(&self, rpc_id: Value, params: Value) {
        let tool_call = params.get("toolCall");
        let title = tool_call
            .and_then(|t| t.get("title"))
            .and_then(Value::as_str)
            .unwrap_or("Tool permission")
            .to_string();
        let name = tool_call
            .and_then(|t| t.get("kind").or_else(|| t.get("name")))
            .and_then(Value::as_str)
            .unwrap_or("tool")
            .to_string();
        let detail = tool_call
            .and_then(|t| t.get("rawInput"))
            .map(|v| {
                if let Some(s) = v.as_str() {
                    s.to_string()
                } else {
                    serde_json::to_string_pretty(v).unwrap_or_default()
                }
            })
            .unwrap_or_default();

        let mut options = Vec::new();
        if let Some(arr) = params.get("options").and_then(Value::as_array) {
            for item in arr {
                let option_id = item
                    .get("optionId")
                    .and_then(Value::as_str)
                    .unwrap_or("")
                    .to_string();
                let opt_name = item
                    .get("name")
                    .and_then(Value::as_str)
                    .unwrap_or(&option_id)
                    .to_string();
                let kind = item
                    .get("kind")
                    .and_then(Value::as_str)
                    .unwrap_or("")
                    .to_string();
                if !option_id.is_empty() {
                    options.push(PermissionOption {
                        option_id,
                        name: opt_name,
                        kind,
                    });
                }
            }
        }

        let risk = classify_acp_tool_risk(&name, &title, tool_call.and_then(|t| t.get("rawInput")));

        let sink_info = {
            let inner = self.inner.lock().await;
            inner.active_turn.as_ref().map(|t| {
                (
                    t.local_session_id.clone(),
                    Arc::clone(&t.db),
                    t.fallback_perm_mode,
                    Arc::clone(&t.auto_approve),
                    t.tx.clone(),
                )
            })
        };

        let Some((local_sid, db, fallback_mode, auto_lock, tx)) = sink_info else {
            let _ = self.respond_permission(rpc_id, "reject").await;
            return;
        };

        // Always read live permission_mode & auto_approve so mid-turn mode switches take effect immediately.
        let live_mode = db
            .get_session(&local_sid)
            .ok()
            .flatten()
            .map_or(fallback_mode, |s| PermissionMode::from_str(&s.permission_mode));
        let live_auto = auto_lock.lock().map(|g| *g).unwrap_or(false);
        let needs_ask = should_ask_permission(live_mode, live_auto, risk);

        if !needs_ask {
            if let Some(allow) = pick_allow_option(&options, live_mode == PermissionMode::FullAccess)
            {
                let _ = self.respond_permission(rpc_id, &allow.option_id).await;
                return;
            }
        }

        let rpc_id_str = match &rpc_id {
            Value::String(s) => s.clone(),
            other => other.to_string(),
        };
        let _ = tx.send(AcpEvent::PermissionRequest {
            rpc_id,
            rpc_id_str,
            title,
            name,
            detail,
            options,
        });
    }

    async fn dispatch_session_update(&self, session_id: Option<&str>, update: &Value) {
        let tx = {
            let inner = self.inner.lock().await;
            match inner.active_turn.as_ref() {
                Some(t)
                    if session_id.is_none()
                        || session_id == Some(t.external_session_id.as_str()) =>
                {
                    t.tx.clone()
                }
                _ => return,
            }
        };

        let kind = update
            .get("sessionUpdate")
            .and_then(Value::as_str)
            .unwrap_or("");
        match kind {
            "agent_thought_chunk" => {
                if let Some(text) = update
                    .pointer("/content/text")
                    .or_else(|| update.get("text"))
                    .and_then(Value::as_str)
                {
                    if !text.is_empty() {
                        let _ = tx.send(AcpEvent::Thought(text.to_string()));
                    }
                }
            }
            "agent_message_chunk" => {
                if let Some(text) = update
                    .pointer("/content/text")
                    .or_else(|| update.get("text"))
                    .and_then(Value::as_str)
                {
                    if !text.is_empty() {
                        let _ = tx.send(AcpEvent::Text(text.to_string()));
                    }
                }
            }
            "tool_call" | "tool_call_update" => {
                let id = update
                    .get("toolCallId")
                    .and_then(Value::as_str)
                    .unwrap_or("")
                    .to_string();
                if id.is_empty() {
                    return;
                }
                let name = update
                    .get("name")
                    .or_else(|| update.get("kind"))
                    .and_then(Value::as_str)
                    .unwrap_or("tool")
                    .to_string();
                let title = update
                    .get("title")
                    .and_then(Value::as_str)
                    .unwrap_or(&name)
                    .to_string();
                let status = update
                    .get("status")
                    .and_then(Value::as_str)
                    .unwrap_or(if kind == "tool_call" {
                        "in_progress"
                    } else {
                        "completed"
                    })
                    .to_string();
                let tool_kind = update
                    .get("kind")
                    .and_then(Value::as_str)
                    .unwrap_or("tool")
                    .to_string();
                let raw_input = update
                    .get("rawInput")
                    .map(stringify_value)
                    .unwrap_or_default();
                let raw_output = update
                    .get("rawOutput")
                    .or_else(|| update.get("content"))
                    .map(stringify_value)
                    .unwrap_or_default();
                let _ = tx.send(AcpEvent::Tool {
                    id,
                    name,
                    title,
                    status,
                    kind: tool_kind,
                    raw_input,
                    raw_output,
                });
            }
            "plan" => {
                if let Some(entries) = update.get("entries").and_then(Value::as_array) {
                    let parsed: Vec<PlanEntry> = entries
                        .iter()
                        .filter_map(|e| {
                            let content = e.get("content").and_then(Value::as_str)?.to_string();
                            let status = e
                                .get("status")
                                .and_then(Value::as_str)
                                .unwrap_or("pending")
                                .to_string();
                            let priority = e
                                .get("priority")
                                .and_then(Value::as_str)
                                .unwrap_or("medium")
                                .to_string();
                            Some(PlanEntry {
                                content,
                                status,
                                priority,
                            })
                        })
                        .collect();
                    if !parsed.is_empty() {
                        let _ = tx.send(AcpEvent::Plan(parsed));
                    }
                }
            }
            "usage_update" => {
                let used = update.get("used").and_then(Value::as_u64).unwrap_or(0);
                let size = update.get("size").and_then(Value::as_u64).unwrap_or(0);
                if used > 0 || size > 0 {
                    let _ = tx.send(AcpEvent::Usage { used, size });
                }
            }
            _ => {}
        }
    }

    async fn ensure_session(
        self: &Arc<Self>,
        existing_external_id: Option<&str>,
        cwd: &Path,
        config: &AcpTurnConfig,
    ) -> Result<String, String> {
        let cwd_str = if cwd.is_dir() {
            cwd.to_string_lossy().to_string()
        } else {
            self.paths.default_workspace().to_string_lossy().to_string()
        };
        let mcp_servers = acp_mcp_servers_json(&self.paths);

        let ext_sid = if let Some(existing) = existing_external_id.filter(|s| !s.trim().is_empty())
        {
            let already_loaded = {
                let inner = self.inner.lock().await;
                inner
                    .proc
                    .as_ref()
                    .is_some_and(|p| p.loaded_sessions.contains(existing))
            };
            if already_loaded {
                existing.to_string()
            } else {
                let load_res = self
                    .send_rpc(
                        "session/load",
                        json!({
                            "sessionId": existing,
                            "cwd": cwd_str,
                            "mcpServers": mcp_servers
                        }),
                        Duration::from_secs(45),
                    )
                    .await;
                match load_res {
                    Ok(load_val) => {
                        let parsed = extract_config_option_state(&load_val);
                        let mut inner = self.inner.lock().await;
                        if let Some(ref mut p) = inner.proc {
                            p.loaded_sessions.insert(existing.to_string());
                            if !parsed.ids.is_empty() {
                                p.session_config_ids.insert(existing.to_string(), parsed.ids);
                            }
                            if parsed.model.is_some() || parsed.mode.is_some() || parsed.effort.is_some() {
                                p.applied_config.insert(
                                    existing.to_string(),
                                    (parsed.model, parsed.mode, parsed.effort),
                                );
                            }
                        }
                        existing.to_string()
                    }
                    Err(_) => self.create_acp_session(&cwd_str, &mcp_servers).await?,
                }
            }
        } else {
            self.create_acp_session(&cwd_str, &mcp_servers).await?
        };

        let (prev_model, prev_mode, prev_effort, mut known_config_ids) = {
            let inner = self.inner.lock().await;
            if let Some(ref p) = inner.proc {
                let (m, md, ef) = p
                    .applied_config
                    .get(&ext_sid)
                    .cloned()
                    .unwrap_or((None, None, None));
                let ids = p.session_config_ids.get(&ext_sid).cloned().unwrap_or_default();
                (m, md, ef, ids)
            } else {
                (None, None, None, HashSet::new())
            }
        };

        let mut next_model = prev_model.clone();
        if let Some(ref model_id) = config.model_id {
            if prev_model.as_deref() != Some(model_id.as_str()) {
                let res = self
                    .send_rpc(
                        "session/set_config_option",
                        json!({
                            "sessionId": ext_sid,
                            "configId": "model",
                            "value": model_id
                        }),
                        Duration::from_secs(15),
                    )
                    .await;
                match res {
                    Ok(val) => {
                        let refreshed = extract_config_option_state(&val);
                        if !refreshed.ids.is_empty() {
                            known_config_ids = refreshed.ids;
                        }
                        next_model = Some(model_id.clone());
                    }
                    Err(_) => {
                        if self
                            .send_rpc(
                                "session/set_model",
                                json!({
                                    "sessionId": ext_sid,
                                    "modelId": model_id
                                }),
                                Duration::from_secs(15),
                            )
                            .await
                            .is_ok()
                        {
                            next_model = Some(model_id.clone());
                        }
                    }
                }
            }
        }

        let mut next_mode = prev_mode.clone();
        if let Some(ref mode_id) = config.mode_id {
            if prev_mode.as_deref() != Some(mode_id.as_str()) {
                let res = self
                    .send_rpc(
                        "session/set_mode",
                        json!({
                            "sessionId": ext_sid,
                            "modeId": mode_id
                        }),
                        Duration::from_secs(10),
                    )
                    .await;
                if res.is_ok() {
                    next_mode = Some(mode_id.clone());
                } else if self
                    .send_rpc(
                        "session/set_config_option",
                        json!({
                            "sessionId": ext_sid,
                            "configId": "mode",
                            "value": mode_id
                        }),
                        Duration::from_secs(10),
                    )
                    .await
                    .is_ok()
                {
                    next_mode = Some(mode_id.clone());
                }
            }
        }

        let mut next_effort = prev_effort.clone();
        if let Some(ref effort) = config.thought_level {
            if !effort.trim().is_empty()
                && effort != "off"
                && prev_effort.as_deref() != Some(effort.as_str())
            {
                // Only send effort RPC when the session advertises an effort config option
                // (or when the runtime didn't advertise configOptions at all).
                let target_config_id: Option<&str> = if known_config_ids.is_empty() {
                    Some("thought_level")
                } else if known_config_ids.contains("thought_level") {
                    Some("thought_level")
                } else if known_config_ids.contains("reasoning_effort") {
                    Some("reasoning_effort")
                } else if known_config_ids.contains("variant") {
                    Some("variant")
                } else {
                    None
                };
                if let Some(cfg_id) = target_config_id {
                    let _ = self
                        .send_rpc(
                            "session/set_config_option",
                            json!({
                                "sessionId": ext_sid,
                                "configId": cfg_id,
                                "value": effort
                            }),
                            Duration::from_secs(10),
                        )
                        .await;
                }
                next_effort = Some(effort.clone());
            }
        }

        {
            let mut inner = self.inner.lock().await;
            if let Some(ref mut p) = inner.proc {
                p.applied_config
                    .insert(ext_sid.clone(), (next_model, next_mode, next_effort));
                if !known_config_ids.is_empty() {
                    p.session_config_ids
                        .insert(ext_sid.clone(), known_config_ids);
                }
            }
        }

        Ok(ext_sid)
    }

    async fn create_acp_session(
        self: &Arc<Self>,
        cwd_str: &str,
        mcp_servers: &Value,
    ) -> Result<String, String> {
        let res = self
            .send_rpc(
                "session/new",
                json!({
                    "cwd": cwd_str,
                    "mcpServers": mcp_servers
                }),
                Duration::from_secs(45),
            )
            .await?;
        let sid = res
            .get("sessionId")
            .and_then(Value::as_str)
            .filter(|s| !s.trim().is_empty())
            .ok_or_else(|| "Missing sessionId in ACP session/new response".to_string())?
            .to_string();
        let parsed = extract_config_option_state(&res);
        {
            let mut inner = self.inner.lock().await;
            if let Some(ref mut p) = inner.proc {
                p.loaded_sessions.insert(sid.clone());
                if !parsed.ids.is_empty() {
                    p.session_config_ids.insert(sid.clone(), parsed.ids);
                }
                if parsed.model.is_some() || parsed.mode.is_some() || parsed.effort.is_some() {
                    p.applied_config.insert(
                        sid.clone(),
                        (parsed.model, parsed.mode, parsed.effort),
                    );
                }
            }
        }
        Ok(sid)
    }

    #[allow(clippy::too_many_arguments)]
    pub async fn run_turn(
        self: &Arc<Self>,
        spec: &AcpLaunchSpec,
        local_session_id: &str,
        existing_external_id: Option<&str>,
        cwd: &Path,
        config: &AcpTurnConfig,
        prompt_text: &str,
        attachments: &[AttachmentRef],
        db: Arc<EngineDb>,
        fallback_perm_mode: PermissionMode,
        auto_approve: Arc<StdMutex<bool>>,
        mut cancel_rx: watch::Receiver<bool>,
        event_tx: mpsc::UnboundedSender<AcpEvent>,
    ) -> Result<AcpTurnOutcome, String> {
        if *cancel_rx.borrow() {
            return Err("Cancelled".to_string());
        }

        let _guard = self.turn_lock.lock().await;
        self.ensure_started(spec, cwd).await?;

        let ext_sid = self
            .ensure_session(existing_external_id, cwd, config)
            .await?;

        let (internal_tx, mut internal_rx) = mpsc::unbounded_channel::<AcpEvent>();
        {
            let mut inner = self.inner.lock().await;
            inner.active_turn = Some(ActiveTurnSink {
                local_session_id: local_session_id.to_string(),
                external_session_id: ext_sid.clone(),
                db,
                fallback_perm_mode,
                auto_approve,
                tx: internal_tx,
            });
        }

        let started = Instant::now();
        let outcome_acc = Arc::new(Mutex::new((
            AcpTurnOutcome {
                external_session_id: ext_sid.clone(),
                ..AcpTurnOutcome::default()
            },
            None::<u64>,
        )));
        let acc_c = Arc::clone(&outcome_acc);
        let fwd_tx = event_tx.clone();
        let collector = tokio::spawn(async move {
            while let Some(ev) = internal_rx.recv().await {
                {
                    let mut acc = acc_c.lock().await;
                    match &ev {
                        AcpEvent::Thought(t) => {
                            if acc.1.is_none() {
                                acc.1 = Some(started.elapsed().as_millis() as u64);
                            }
                            acc.0.thought.push_str(t);
                        }
                        AcpEvent::Text(t) => {
                            if acc.1.is_none() {
                                acc.1 = Some(started.elapsed().as_millis() as u64);
                            }
                            acc.0.text.push_str(t);
                        }
                        AcpEvent::Usage { used, .. } => {
                            if *used > 0 {
                                acc.0.input_tokens = *used;
                            }
                        }
                        _ => {}
                    }
                }
                let _ = fwd_tx.send(ev);
            }
        });

        let prompt_blocks = build_acp_prompt_blocks(prompt_text, attachments);
        let prompt_fut = self.send_rpc(
            "session/prompt",
            json!({
                "sessionId": ext_sid,
                "prompt": prompt_blocks
            }),
            Duration::from_secs(30 * 60),
        );
        tokio::pin!(prompt_fut);

        let rpc_result = tokio::select! {
            biased;
            _ = cancel_rx.changed() => {
                if *cancel_rx.borrow() {
                    let _ = self.write_json_line(&json!({
                        "jsonrpc": "2.0",
                        "method": "session/cancel",
                        "params": { "sessionId": ext_sid }
                    })).await;
                    // Give the server a brief moment to settle the cancelled turn before dropping.
                    let _ = tokio::time::timeout(Duration::from_secs(3), &mut prompt_fut).await;
                    Err("Cancelled".to_string())
                } else {
                    prompt_fut.await
                }
            }
            res = &mut prompt_fut => res,
        };

        {
            let mut inner = self.inner.lock().await;
            inner.active_turn = None;
        }
        let _ = collector.await;

        let (mut outcome, first_ms) = outcome_acc.lock().await.clone();
        outcome.duration_ms = started.elapsed().as_millis() as u64;
        outcome.first_token_ms = first_ms.unwrap_or(outcome.duration_ms);

        match rpc_result {
            Ok(val) => {
                if let Some(u) = val.get("usage") {
                    if let Some(inp) = u
                        .get("inputTokens")
                        .or_else(|| u.get("input_tokens"))
                        .and_then(Value::as_u64)
                    {
                        outcome.input_tokens = inp;
                    }
                    if let Some(out) = u
                        .get("outputTokens")
                        .or_else(|| u.get("output_tokens"))
                        .and_then(Value::as_u64)
                    {
                        outcome.output_tokens = out;
                    }
                    if let Some(cache) = u
                        .get("cacheReadTokens")
                        .or_else(|| u.get("cache_read_tokens"))
                        .and_then(Value::as_u64)
                    {
                        outcome.cache_read_tokens = cache;
                    }
                }
                Ok(outcome)
            }
            Err(e) => Err(e),
        }
    }
}

fn stringify_value(v: &Value) -> String {
    match v {
        Value::Null => String::new(),
        Value::String(s) => s.clone(),
        other => serde_json::to_string_pretty(other).unwrap_or_default(),
    }
}

fn build_acp_prompt_blocks(text: &str, attachments: &[AttachmentRef]) -> Vec<Value> {
    let mut blocks = Vec::new();
    let mut file_notes = Vec::new();

    for att in attachments {
        let orig_path = Path::new(&att.path);
        if att.kind == "IMAGE" {
            let (inline_path, inline_mime, using_downscaled) = att
                .model_path
                .as_deref()
                .map(Path::new)
                .filter(|p| p.is_file())
                .map(|p| {
                    let m = att
                        .model_mime_type
                        .as_deref()
                        .filter(|s| !s.trim().is_empty())
                        .unwrap_or(&att.mime_type);
                    (p, m, true)
                })
                .unwrap_or((orig_path, att.mime_type.as_str(), false));
            let inline_size = fs::metadata(inline_path).map(|m| m.len()).unwrap_or(u64::MAX);
            if inline_size <= 8 * 1024 * 1024 {
                if let Ok(bytes) = fs::read(inline_path) {
                    let encoded = base64::engine::general_purpose::STANDARD.encode(bytes);
                    blocks.push(json!({
                        "type": "image",
                        "data": encoded,
                        "mimeType": inline_mime
                    }));
                    if using_downscaled {
                        file_notes.push(format!(
                            "[Attached image: {} — original HD file saved at {}]",
                            att.name, att.path
                        ));
                    }
                    continue;
                }
            }
        }
        let actual_size = fs::metadata(orig_path).map(|m| m.len()).unwrap_or(u64::MAX);
        if actual_size <= 128 * 1024 {
            if let Ok(raw) = fs::read_to_string(orig_path) {
                let clipped: String = raw.chars().take(6000).collect();
                file_notes.push(format!(
                    "[Attached file: {} ({})]\n```\n{}\n```",
                    att.name, att.path, clipped
                ));
                continue;
            }
        }
        file_notes.push(format!(
            "[Attached file: {} ({}, {} bytes) — inspect via read_file]",
            att.name, att.path, att.size
        ));
    }

    let full_text = if file_notes.is_empty() {
        text.to_string()
    } else if text.trim().is_empty() {
        file_notes.join("\n\n")
    } else {
        format!("{}\n\n{}", text, file_notes.join("\n\n"))
    };

    blocks.push(json!({
        "type": "text",
        "text": full_text
    }));
    blocks
}

#[cfg(test)]
mod tests {
    use super::*;

    fn opt(id: &str, name: &str, kind: &str) -> PermissionOption {
        PermissionOption {
            option_id: id.to_string(),
            name: name.to_string(),
            kind: kind.to_string(),
        }
    }

    #[test]
    fn risk_classification_handles_readonly_write_and_destructive() {
        assert_eq!(
            classify_acp_tool_risk("read_file", "Read Cargo.toml", None),
            ToolRisk::ReadOnly
        );
        assert_eq!(
            classify_acp_tool_risk(
                "execute",
                "ls -la",
                Some(&json!({ "CommandLine": "ls -la" }))
            ),
            ToolRisk::ReadOnly
        );
        assert_eq!(
            classify_acp_tool_risk("edit_file", "Edit main.rs", None),
            ToolRisk::WorkspaceWrite
        );
        assert_eq!(
            classify_acp_tool_risk(
                "execute",
                "rm -rf /",
                Some(&json!({ "CommandLine": "rm -rf /" }))
            ),
            ToolRisk::Destructive
        );
        assert_eq!(
            classify_acp_tool_risk(
                "bash",
                "cat Cargo.toml",
                Some(&json!({ "command": "cat Cargo.toml" }))
            ),
            ToolRisk::ReadOnly
        );
        assert_eq!(
            classify_acp_tool_risk(
                "bash",
                "cargo build",
                Some(&json!({ "command": "cargo build" }))
            ),
            ToolRisk::Shell
        );
    }

    #[test]
    fn pick_allow_option_prefers_once_and_ignores_reject() {
        let opts = vec![
            opt("reject_once", "Deny", "reject_once"),
            opt("allow_always", "Always allow", "allow_always"),
            opt("allow_once", "Allow once", "allow_once"),
        ];
        assert_eq!(
            pick_allow_option(&opts, false).map(|o| o.option_id.as_str()),
            Some("allow_once")
        );

        let custom = vec![
            opt("cancel", "Cancel", ""),
            opt("proceed_action", "Proceed", ""),
        ];
        assert_eq!(
            pick_allow_option(&custom, false).map(|o| o.option_id.as_str()),
            Some("proceed_action")
        );

        let opaque = vec![opt("deny", "No", "reject"), opt("opt_1", "Continue", "")];
        assert_eq!(
            pick_allow_option(&opaque, true).map(|o| o.option_id.as_str()),
            Some("opt_1")
        );
    }
}
