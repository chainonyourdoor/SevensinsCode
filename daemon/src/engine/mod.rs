//! Sevensins Native Agent Engine (`AgentKind::Sevensins`).
//!
//! Runs directly inside `sevensinsd` on real Linux with SQLite WAL persistence,
//! concurrent multi-session execution, direct multi-provider streaming (OpenAI,
//! Responses, Anthropic, Gemini), key rotation & fallback chains, mid-run
//! steering, `/btw` side threads, durable gzip file checkpoints, and built-in
//! slash commands.

pub mod db;
pub mod goal;
pub mod history;
pub mod hooks;
pub mod llm;
pub mod runner;
pub mod scheduler;
pub mod subagent;
pub mod summarize;
pub mod telegram;
pub mod tools;

use crate::config::{load_daemon_prefs, save_daemon_prefs, DaemonPaths, DAEMON_VERSION};
use crate::engine::db::{
    AutomationRecord, EngineDb, FileCheckpointMeta, GoalRecord, NativeSessionRecord,
    QueuedPromptItem, UsageSummary,
};
use crate::engine::goal::{
    build_goal_turn_prompt, check_goal_budget, is_waitable_quota_error, parse_goal_slash_spec,
    quota_wait_delay_secs, run_goal_llm_verifier, run_goal_shell_check, save_goal_status,
    GoalStartSpec, GoalSummary,
};
use crate::engine::llm::router::{resolve_target, stream_with_resilience};
use crate::engine::llm::{
    estimate_context_window, thinking_options_for_model, LlmContentPart, LlmMessage, LlmRequest,
    ThinkingLevel,
};
use crate::engine::runner::{build_system_prompt, run_agent_turn, RunParams, SessionRun};
use crate::engine::tools::codegraph::build_repo_map;
use crate::engine::tools::device_rpc::DeviceBridge;
use crate::engine::tools::mcp::McpHub;
use crate::providers::{load_effective_providers, provider_prefix, ProvidersStore};
use crate::types::{
    AttachmentRef, ChatMessage, HubStateSnapshot, PendingPermission, SessionSummary, ToolCallState,
};
use reqwest::Client;
use serde_json::{json, Value};
use std::collections::{HashMap, HashSet};
use std::path::{Path, PathBuf};
use std::sync::{Arc, Mutex as StdMutex};
use std::time::Duration;
use tokio::sync::{broadcast, watch, Mutex};

pub struct NativeEngine {
    pub paths: DaemonPaths,
    pub db: Arc<EngineDb>,
    pub mcp: Arc<McpHub>,
    pub device_bridge: Arc<DeviceBridge>,
    pub infinite_acp: Arc<crate::acp_client::AcpClient>,
    pub agy_acp: Arc<crate::acp_client::AcpClient>,
    pub http: Client,
    pub events: broadcast::Sender<Value>,
    active_session_id: Arc<Mutex<Option<String>>>,
    runs: Arc<Mutex<HashMap<String, Arc<SessionRun>>>>,
    goal_cancels: Arc<Mutex<HashMap<String, watch::Sender<bool>>>>,
    auto_approve: Arc<StdMutex<bool>>,
    /// Sessions with a `/compact` running in the background.
    compacting: Arc<Mutex<HashSet<String>>>,
}

impl NativeEngine {
    pub fn new(
        paths: DaemonPaths,
        http: Client,
        events: broadcast::Sender<Value>,
    ) -> Result<Arc<Self>, String> {
        #[allow(deprecated)]
        let _ = rustls::crypto::ring::default_provider().install_default();
        let db = Arc::new(EngineDb::open(&paths.engine_db_file())?);
        let mcp = Arc::new(McpHub::new(paths.clone(), http.clone()));
        let device_bridge = Arc::new(DeviceBridge::new(events.clone()));
        let infinite_acp = crate::acp_client::AcpClient::new(paths.clone());
        let agy_acp = crate::acp_client::AcpClient::new(paths.clone());
        let prefs = load_daemon_prefs(&paths);
        let _ = crate::profiles::ensure_profiles_store(&paths);
        Ok(Arc::new(Self {
            paths,
            db,
            mcp,
            device_bridge,
            infinite_acp,
            agy_acp,
            http,
            events,
            active_session_id: Arc::new(Mutex::new(None)),
            runs: Arc::new(Mutex::new(HashMap::new())),
            goal_cancels: Arc::new(Mutex::new(HashMap::new())),
            compacting: Arc::new(Mutex::new(HashSet::new())),
            auto_approve: Arc::new(StdMutex::new(prefs.auto_approve)),
        }))
    }

    pub fn start_background_services(self: &Arc<Self>) {
        scheduler::spawn_scheduler_loop(Arc::clone(self));
        telegram::spawn_telegram_bot_loop(Arc::clone(self));

        // Pre-warm the active ACP runtime in the background so the first chat turn
        // after daemon/container startup doesn't pay a 2-6s cold-spawn penalty.
        let engine = Arc::clone(self);
        tokio::spawn(async move {
            let prefs = load_daemon_prefs(&engine.paths);
            let default_cwd = prefs
                .last_cwd
                .as_deref()
                .map(PathBuf::from)
                .filter(|p| p.is_dir())
                .unwrap_or_else(|| engine.paths.default_workspace());
            let last_model = prefs
                .last_config
                .get("model")
                .map(|s| s.as_str())
                .unwrap_or("");

            if last_model.starts_with(&format!("{}/", crate::infinite::INFINITE_PROVIDER_ID)) {
                if let Some(bin) = crate::infinite::find_opencode_binary(&engine.paths) {
                    crate::infinite::register_opencode_plugin(&engine.paths);
                    let spec = crate::infinite::build_opencode_acp_spec(&engine.paths, bin);
                    engine.infinite_acp.prewarm(&spec, &default_cwd).await;
                }
            } else if last_model.is_empty()
                || last_model.starts_with(&format!("{}/", crate::agy::AGY_PROVIDER_ID))
            {
                if let Some(binary) = crate::agy::find_agy_binary(&engine.paths) {
                    if !crate::agy::list_signed_in_accounts(&engine.paths).is_empty() {
                        let spec = crate::acp_client::AcpLaunchSpec {
                            label: "Agy".to_string(),
                            binary,
                            args: vec!["acp".to_string()],
                            env: crate::agy::agy_cmd_env(&engine.paths.home_dir),
                        };
                        engine.agy_acp.prewarm(&spec, &default_cwd).await;
                    }
                }
            }
        });
    }

    /// True while restarting the daemon would cut off work in progress.
    pub async fn has_active_work(&self) -> bool {
        !self.runs.lock().await.is_empty()
            || !self.goal_cancels.lock().await.is_empty()
            || !self.compacting.lock().await.is_empty()
    }

    pub fn set_auto_approve(&self, enabled: bool) {
        if let Ok(mut g) = self.auto_approve.lock() {
            *g = enabled;
        }
    }

    #[cfg(test)]
    pub async fn active_session_id(&self) -> Option<String> {
        self.active_session_id.lock().await.clone()
    }

    async fn ensure_active_session(&self, cwd: Option<String>) -> Result<String, String> {
        let existing = self.active_session_id.lock().await.clone();
        match existing {
            Some(s) => Ok(s),
            None => self.new_session(cwd).await,
        }
    }

    pub async fn build_snapshot(&self) -> HubStateSnapshot {
        let prefs = load_daemon_prefs(&self.paths);
        let store = load_effective_providers(&self.paths);
        let sessions_recs = self.db.list_sessions(200).unwrap_or_default();
        let sessions: Vec<SessionSummary> = sessions_recs.iter().map(|s| s.to_summary()).collect();

        let active_id = self.active_session_id.lock().await.clone();
        let active_rec = active_id
            .as_deref()
            .and_then(|id| self.db.get_session(id).ok().flatten());

        let default_cwd = prefs
            .last_cwd
            .clone()
            .filter(|p| Path::new(p).is_dir())
            .unwrap_or_else(|| self.paths.default_workspace().to_string_lossy().to_string());

        let (
            cwd,
            title,
            messages,
            busy,
            pending_permissions,
            context_usage,
            model_ref,
            plan_model_ref,
            subagent_model_ref,
            mode,
            thought_level,
            perm_mode,
            active_goal,
            queue_count,
        ) = if let Some(rec) = active_rec {
            let run_opt = self.runs.lock().await.get(&rec.id).cloned();
            let goal_running = self.goal_cancels.lock().await.contains_key(&rec.id);
            let (msgs, is_busy, perms) = if let Some(run) = run_opt {
                let m = run.live_messages.lock().await.clone();
                let p: Vec<PendingPermission> =
                    run.pending_permissions.lock().await.values().cloned().collect();
                (m, true, p)
            } else {
                let m = self.db.load_messages(&rec.id).unwrap_or_default();
                (m, goal_running, Vec::new())
            };
            let goal_summary = self
                .db
                .latest_goal_for_session(&rec.id)
                .ok()
                .flatten()
                .map(|g| GoalSummary::from(&g));
            let q_count = self
                .db
                .list_queued_prompts(&rec.id)
                .map(|q| q.len())
                .unwrap_or(0);
            (
                rec.cwd.clone(),
                rec.title.clone(),
                msgs,
                is_busy,
                perms,
                rec.context_usage(),
                rec.model_ref.clone(),
                rec.plan_model_ref.clone(),
                rec.subagent_model_ref.clone(),
                rec.mode.clone(),
                rec.thought_level.clone(),
                rec.permission_mode.clone(),
                goal_summary,
                q_count,
            )
        } else {
            let saved = &prefs.last_config;
            let def_model = saved
                .get("model")
                .cloned()
                .unwrap_or_else(|| default_model_ref(&store));
            let def_plan = saved.get("plan_model").cloned().unwrap_or_default();
            let def_sub = saved.get("subagent_model").cloned().unwrap_or_default();
            let def_mode = saved
                .get("mode")
                .cloned()
                .unwrap_or_else(|| "code".to_string());
            let def_think = saved
                .get("thought_level")
                .cloned()
                .unwrap_or_else(|| "medium".to_string());
            let def_perm = saved
                .get("permission")
                .cloned()
                .unwrap_or_else(|| "confirm_risky".to_string());
            (
                default_cwd,
                String::new(),
                Vec::new(),
                false,
                Vec::new(),
                None,
                def_model,
                def_plan,
                def_sub,
                def_mode,
                def_think,
                def_perm,
                None,
                0,
            )
        };

        let caveman_mode = prefs
            .last_config
            .get("caveman")
            .cloned()
            .unwrap_or_else(|| "off".to_string());
        let config_options = build_config_options(
            &self.paths,
            &store,
            &model_ref,
            &plan_model_ref,
            &subagent_model_ref,
            &thought_level,
            &mode,
            &perm_mode,
            &caveman_mode,
        );

        HubStateSnapshot {
            ready: true,
            busy,
            daemon_version: DAEMON_VERSION.to_string(),
            session_id: active_id,
            cwd,
            title,
            messages,
            sessions,
            config_options,
            available_commands: native_slash_commands(),
            context_usage,
            auto_approve: prefs.auto_approve,
            pending_permissions,
            last_error: None,
            active_goal,
            queue_count,
            device_bridge_connected: self.device_bridge.connected_count() > 0,
            active_profile_name: crate::profiles::active_profile_meta(&self.paths).name,
            pending_skills: crate::profiles::load_pending_skills(&self.paths),
        }
    }

    pub async fn broadcast_state(&self) {
        let snap = self.build_snapshot().await;
        let _ = self.events.send(json!({
            "type": "state",
            "state": snap
        }));
    }

    pub async fn active_cwd(&self) -> String {
        let sid = self.active_session_id.lock().await.clone();
        sid.and_then(|id| self.db.get_session(&id).ok().flatten())
            .map(|s| s.cwd)
            .filter(|c| !c.trim().is_empty())
            .unwrap_or_else(|| self.paths.default_workspace().to_string_lossy().to_string())
    }

    pub async fn list_sessions(&self) -> Result<Vec<SessionSummary>, String> {
        let recs = self.db.list_sessions(200)?;
        Ok(recs.into_iter().map(|s| s.to_summary()).collect())
    }

    pub async fn new_session(&self, cwd_override: Option<String>) -> Result<String, String> {
        let mut prefs = load_daemon_prefs(&self.paths);
        let cwd = cwd_override
            .filter(|c| Path::new(c).is_dir())
            .or_else(|| prefs.last_cwd.clone().filter(|p| Path::new(p).is_dir()))
            .unwrap_or_else(|| self.paths.default_workspace().to_string_lossy().to_string());
        prefs.last_cwd = Some(cwd.clone());
        let _ = save_daemon_prefs(&self.paths, &prefs);

        let store = load_effective_providers(&self.paths);
        let saved = &prefs.last_config;
        let model_ref = saved
            .get("model")
            .filter(|v| resolve_target(&store, v).is_some())
            .cloned()
            .unwrap_or_else(|| default_model_ref(&store));
        let plan_model_ref = saved
            .get("plan_model")
            .filter(|v| !v.is_empty() && resolve_target(&store, v).is_some())
            .cloned()
            .unwrap_or_default();
        let subagent_model_ref = saved
            .get("subagent_model")
            .filter(|v| !v.is_empty() && resolve_target(&store, v).is_some())
            .cloned()
            .unwrap_or_default();
        let mode = saved
            .get("mode")
            .cloned()
            .unwrap_or_else(|| "code".to_string());
        let thought_level = saved
            .get("thought_level")
            .cloned()
            .unwrap_or_else(|| "medium".to_string());
        let permission_mode = saved
            .get("permission")
            .cloned()
            .unwrap_or_else(|| "confirm_risky".to_string());

        let id = format!("ss-{}", uuid::Uuid::new_v4());
        let now = chrono::Utc::now().timestamp_millis();
        let rec = NativeSessionRecord {
            id: id.clone(),
            title: String::new(),
            cwd,
            model_ref: model_ref.clone(),
            plan_model_ref,
            subagent_model_ref,
            mode,
            thought_level,
            permission_mode,
            summary: String::new(),
            pinned_instructions: String::new(),
            auto_compact_tokens: None,
            context_used: 0,
            context_size: estimate_context_window(&model_ref),
            total_input_tokens: 0,
            total_output_tokens: 0,
            total_cache_read: 0,
            created_at: now,
            updated_at: now,
        };
        self.db.create_session(&rec)?;
        *self.active_session_id.lock().await = Some(id.clone());
        self.broadcast_state().await;
        Ok(id)
    }

    pub async fn load_session(&self, session_id: &str, cwd_opt: Option<String>) -> Result<(), String> {
        let mut rec = self
            .db
            .get_session(session_id)?
            .ok_or_else(|| "Session not found".to_string())?;
        if let Some(c) = cwd_opt.filter(|p| Path::new(p).is_dir()) {
            if rec.cwd != c {
                rec.cwd = c.clone();
                let _ = self.db.update_session(&rec);
                let mut prefs = load_daemon_prefs(&self.paths);
                prefs.last_cwd = Some(c);
                let _ = save_daemon_prefs(&self.paths, &prefs);
            }
        }
        *self.active_session_id.lock().await = Some(rec.id);
        self.broadcast_state().await;
        Ok(())
    }

    pub async fn fork_session(&self) -> Result<String, String> {
        let sid = self
            .active_session_id
            .lock()
            .await
            .clone()
            .ok_or_else(|| "No active session to fork".to_string())?;
        let new_id = format!("ss-{}", uuid::Uuid::new_v4());
        let now = chrono::Utc::now().timestamp_millis();
        self.db.fork_session(&sid, &new_id, now)?;
        *self.active_session_id.lock().await = Some(new_id.clone());
        self.broadcast_state().await;
        Ok(new_id)
    }

    pub async fn rename_session(&self, id: &str, new_title: &str) -> Result<String, String> {
        let clean = new_title.trim();
        if clean.is_empty() || clean.chars().count() > 100 || clean.chars().any(char::is_control) {
            return Err("Invalid session title".to_string());
        }
        if !self.db.rename_session(id, clean)? {
            return Err("Session not found".to_string());
        }
        self.broadcast_state().await;
        Ok(clean.to_string())
    }

    pub async fn delete_session(&self, id: &str) -> Result<(), String> {
        let gc = self.goal_cancels.lock().await.remove(id);
        if let Some(gc) = gc {
            let _ = gc.send(true);
        }
        let run = self.runs.lock().await.remove(id);
        if let Some(run) = run {
            run.cancel();
        }
        if !self.db.delete_session(id)? {
            return Err("Session not found".to_string());
        }
        if let Some(conv_id) = crate::agy::forget_mapped_agy_conv(&self.paths, id) {
            crate::agy::spawn_clean_agy_conversation(self.paths.clone(), conv_id);
        }
        crate::infinite::forget_mapped_opencode_session(&self.paths, id);
        {
            let mut active = self.active_session_id.lock().await;
            if active.as_deref() == Some(id) {
                *active = None;
            }
        }
        self.broadcast_state().await;
        Ok(())
    }

    pub async fn set_config_option(&self, config_id: &str, value: &str) -> Result<(), String> {
        let sid = self.ensure_active_session(None).await?;
        let mut rec = self
            .db
            .get_session(&sid)?
            .ok_or_else(|| "Active session not found".to_string())?;
        match config_id {
            "model" => {
                rec.model_ref = value.to_string();
                rec.context_size = estimate_context_window(value);
                let store = load_effective_providers(&self.paths);
                let api_mode = resolve_target(&store, value).map(|t| t.provider.api_mode);
                let allowed = resolve_thinking_options(&self.paths, value, api_mode);
                if !allowed.iter().any(|(v, _, _)| *v == rec.thought_level) {
                    rec.thought_level = allowed
                        .iter()
                        .find(|(v, _, _)| *v == "medium")
                        .or_else(|| allowed.last())
                        .map(|(v, _, _)| (*v).to_string())
                        .unwrap_or_else(|| "off".to_string());
                }
            }
            "plan_model" => {
                rec.plan_model_ref = if value == "same" {
                    String::new()
                } else {
                    value.to_string()
                };
            }
            "subagent_model" => {
                rec.subagent_model_ref = if value == "same" {
                    String::new()
                } else {
                    value.to_string()
                };
            }
            "thought_level" => rec.thought_level = ThinkingLevel::from_str(value).as_str().to_string(),
            "mode" => {
                rec.mode = match value {
                    "plan" => "plan".to_string(),
                    "chat" => "chat".to_string(),
                    _ => "code".to_string(),
                };
            }
            "permission" => {
                rec.permission_mode = value.to_string();
                // Picking a mode is the newest word: forget an earlier "Always allow".
                self.set_auto_approve(false);
                let mut prefs = load_daemon_prefs(&self.paths);
                prefs.auto_approve = false;
                let _ = save_daemon_prefs(&self.paths, &prefs);
            }
            "caveman" => {
                let normalized = match value {
                    "lite" | "full" | "ultra" => value.to_string(),
                    _ => "off".to_string(),
                };
                let mut prefs = load_daemon_prefs(&self.paths);
                prefs.last_config.insert("caveman".to_string(), normalized);
                let _ = save_daemon_prefs(&self.paths, &prefs);
                self.broadcast_state().await;
                return Ok(());
            }
            _ => return Err(format!("Unsupported config option: {config_id}")),
        }
        self.db.update_session(&rec)?;

        let mut prefs = load_daemon_prefs(&self.paths);
        prefs
            .last_config
            .insert(config_id.to_string(), value.to_string());
        let _ = save_daemon_prefs(&self.paths, &prefs);

        // If the user upgraded permission mode mid-turn (e.g. Confirm All -> Full Access),
        // immediately approve any currently-blocking permission prompts allowed by the new mode.
        if config_id == "permission" {
            let new_mode = crate::engine::runner::PermissionMode::from_str(value);
            if matches!(
                new_mode,
                crate::engine::runner::PermissionMode::FullAuto
                    | crate::engine::runner::PermissionMode::FullAccess
            ) {
                let run_opt = self.runs.lock().await.get(&sid).cloned();
                if let Some(run) = run_opt {
                    let pending: Vec<PendingPermission> =
                        run.pending_permissions.lock().await.values().cloned().collect();
                    let full_access = new_mode == crate::engine::runner::PermissionMode::FullAccess;
                    for perm in pending {
                        if perm.tool_name.eq_ignore_ascii_case("ask_user") {
                            continue;
                        }
                        let risk = crate::acp_client::classify_acp_tool_risk(
                            &perm.tool_name,
                            &perm.tool_title,
                            serde_json::from_str::<Value>(&perm.tool_detail).ok().as_ref(),
                        );
                        if !crate::engine::runner::should_ask_permission(new_mode, false, risk) {
                            if let Some(allow) =
                                crate::acp_client::pick_allow_option(&perm.options, full_access)
                            {
                                let _ = run
                                    .resolve_permission(&perm.rpc_id_str, &allow.option_id)
                                    .await;
                            }
                        }
                    }
                }
            }
        }

        self.broadcast_state().await;
        Ok(())
    }

    pub async fn cancel_turn(&self) -> Result<(), String> {
        let sid = self.active_session_id.lock().await.clone();
        if let Some(id) = sid {
            let gc = self.goal_cancels.lock().await.remove(&id);
            if let Some(gc) = gc {
                let _ = gc.send(true);
                if let Ok(Some(mut g)) = self.db.latest_goal_for_session(&id) {
                    if g.status == "running" || g.status == "waiting_quota" {
                        save_goal_status(&self.db, &mut g, "stopped", None, None);
                    }
                }
            }
            let run = self.runs.lock().await.get(&id).cloned();
            if let Some(run) = run {
                run.cancel();
            }
            self.broadcast_state().await;
        }
        Ok(())
    }

    pub async fn resolve_permission(
        &self,
        rpc_id: &str,
        option_id: &str,
        enable_auto_approve: bool,
    ) -> Result<(), String> {
        if enable_auto_approve {
            self.set_auto_approve(true);
            let mut prefs = load_daemon_prefs(&self.paths);
            prefs.auto_approve = true;
            let _ = save_daemon_prefs(&self.paths, &prefs);
        }
        let runs: Vec<Arc<SessionRun>> = self.runs.lock().await.values().cloned().collect();
        for run in runs {
            if run.resolve_permission(rpc_id, option_id).await.is_ok() {
                return Ok(());
            }
        }
        Err("Permission request not found".to_string())
    }

    pub async fn list_checkpoints(
        &self,
        session_id: Option<&str>,
    ) -> Result<Vec<FileCheckpointMeta>, String> {
        let sid = match session_id {
            Some(s) if !s.trim().is_empty() => s.to_string(),
            _ => self
                .active_session_id
                .lock()
                .await
                .clone()
                .ok_or_else(|| "No active session".to_string())?,
        };
        self.db.list_checkpoints(&sid, None, 100)
    }

    pub async fn rewind_checkpoint(&self, checkpoint_id: &str) -> Result<String, String> {
        let blob = self
            .db
            .load_checkpoint(checkpoint_id)?
            .ok_or_else(|| format!("Checkpoint '{checkpoint_id}' not found"))?;
        let path = PathBuf::from(&blob.meta.file_path);
        match blob.before_bytes {
            Some(bytes) => {
                crate::config::atomic_write(&path, &bytes, 0o644)
                    .map_err(|e| format!("Restore failed: {e}"))?;
                Ok(format!("Restored {} to state before {}", path.display(), checkpoint_id))
            }
            None => {
                if path.exists() {
                    std::fs::remove_file(&path).map_err(|e| format!("Remove failed: {e}"))?;
                }
                Ok(format!("Removed created file {} (checkpoint {})", path.display(), checkpoint_id))
            }
        }
    }

    pub async fn list_queue(&self, session_id: Option<&str>) -> Result<Vec<QueuedPromptItem>, String> {
        let sid = match session_id {
            Some(s) if !s.trim().is_empty() => s.to_string(),
            _ => self
                .active_session_id
                .lock()
                .await
                .clone()
                .unwrap_or_default(),
        };
        if sid.is_empty() {
            return Ok(Vec::new());
        }
        self.db.list_queued_prompts(&sid)
    }

    pub async fn enqueue_prompt(
        self: &Arc<Self>,
        text: String,
        attachments: Vec<AttachmentRef>,
        steer_mode: String,
    ) -> Result<QueuedPromptItem, String> {
        let sid = self.ensure_active_session(None).await?;
        let item = QueuedPromptItem {
            id: format!("q-{}", &uuid::Uuid::new_v4().to_string()[..10]),
            session_id: sid.clone(),
            text,
            attachments,
            steer_mode: if steer_mode == "after_task" {
                "after_task".to_string()
            } else {
                "steer".to_string()
            },
            created_at: chrono::Utc::now().timestamp_millis(),
        };
        self.db.enqueue_prompt(&item)?;
        Ok(item)
    }

    pub async fn send_prompt(
        self: &Arc<Self>,
        text: String,
        attachments: Vec<AttachmentRef>,
    ) -> Result<(), String> {
        let sid = self.ensure_active_session(None).await?;

        let trimmed = text.trim();
        // `/btw <question>` runs immediately in parallel even while the session is busy!
        if let Some(rest) = trimmed.strip_prefix("/btw") {
            let question = rest.trim().to_string();
            if question.is_empty() {
                return Err("Usage: /btw <side question>".to_string());
            }
            return self.run_side_question(&sid, question).await;
        }

        if self.compacting.lock().await.contains(&sid) {
            return Err("Still compacting, send it again in a moment".to_string());
        }

        // If session is already busy, steer it mid-run without killing the active turn!
        let existing_run = self.runs.lock().await.get(&sid).cloned();
        if let Some(active_run) = existing_run {
            let user_msg = ChatMessage {
                id: format!("u-{}", uuid::Uuid::new_v4()),
                role: "USER".to_string(),
                text: text.clone(),
                thought: String::new(),
                attachments: attachments.clone(),
                tools: Vec::new(),
                plan: Vec::new(),
                streaming: false,
                timestamp: chrono::Utc::now().timestamp_millis(),
                error: None,
            };
            let seq = {
                let mut live = active_run.live_messages.lock().await;
                let idx = live.len() as i64;
                live.push(user_msg.clone());
                idx
            };
            let _ = self.db.upsert_message(&sid, seq, &user_msg);
            let _ = active_run.steering_tx.send((text, attachments));
            self.broadcast_state().await;
            return Ok(());
        }

        // Handle built-in instant slash commands when idle
        if trimmed.starts_with('/') {
            // /goal start / stop / resume / status
            if let Some(rest) = trimmed.strip_prefix("/goal") {
                let arg = rest.trim();
                if arg.eq_ignore_ascii_case("stop") {
                    self.stop_goal(Some(&sid)).await?;
                    self.append_instant_exchange(&sid, trimmed, "Stopped active goal.").await?;
                    self.broadcast_state().await;
                    return Ok(());
                } else if arg.eq_ignore_ascii_case("resume") {
                    let g = self.resume_goal(Some(&sid)).await?;
                    self.append_instant_exchange(
                        &sid,
                        trimmed,
                        &format!("Resuming goal ({}/{} turns): {}", g.turns_used, g.max_turns, g.objective),
                    )
                    .await?;
                    self.broadcast_state().await;
                    return Ok(());
                } else if arg.is_empty() || arg.eq_ignore_ascii_case("status") {
                    let reply = match self.db.latest_goal_for_session(&sid)? {
                        Some(g) => format!(
                            "**Goal Status: {}**\n- Objective: {}\n- Turns: {}/{}\n- Verify: `{}`\n- Last check: {}",
                            g.status,
                            g.objective,
                            g.turns_used,
                            g.max_turns,
                            if g.verify_command.is_empty() { "LLM verifier" } else { &g.verify_command },
                            if g.last_check_output.is_empty() { "none yet" } else { g.last_check_output.lines().next().unwrap_or("") }
                        ),
                        None => "No goal in this session yet. Start one with `/goal <objective> [--check \"cargo test\"] [--turns 10]`.".to_string(),
                    };
                    self.append_instant_exchange(&sid, trimmed, &reply).await?;
                    self.broadcast_state().await;
                    return Ok(());
                } else {
                    let spec = parse_goal_slash_spec(arg)?;
                    self.start_goal(Some(&sid), spec).await?;
                    return Ok(());
                }
            }
            if trimmed.split_whitespace().next() == Some("/compact") {
                return self.start_compaction(sid, trimmed).await;
            }
            if let Some(reply) = self.try_handle_slash_command(&sid, trimmed).await? {
                let report = match trimmed.split_whitespace().next() {
                    Some("/doctor") => Some(("doctor", "Engine doctor")),
                    Some("/cost") => Some(("cost", "Token usage")),
                    _ => None,
                };
                match report {
                    Some((name, title)) => {
                        let id = self.append_instant_exchange(&sid, trimmed, "").await?;
                        let card = ToolCallState {
                            tool_call_id: id.clone(),
                            name: name.to_string(),
                            title: title.to_string(),
                            status: "completed".to_string(),
                            kind: "report".to_string(),
                            raw_input: String::new(),
                            raw_output: reply,
                        };
                        self.set_message_tool(&sid, &id, card).await?;
                    }
                    None => {
                        self.append_instant_exchange(&sid, trimmed, &reply).await?;
                    }
                }
                self.broadcast_state().await;
                return Ok(());
            }
        }

        self.start_session_turn(sid, text, attachments).await
    }

    async fn start_session_turn(
        self: &Arc<Self>,
        sid: String,
        text: String,
        attachments: Vec<AttachmentRef>,
    ) -> Result<(), String> {
        let mut session = self
            .db
            .get_session(&sid)?
            .ok_or_else(|| "Session not found".to_string())?;

        // Ensure model is still valid or resolve default from active providers
        let store = load_effective_providers(&self.paths);
        if resolve_target(&store, &session.model_ref).is_none() {
            let def = default_model_ref(&store);
            if def.is_empty() {
                return Err(
                    "No API provider configured yet. Add one in Settings -> Sevensins.".to_string(),
                );
            }
            session.model_ref = def;
        }

        let mut msgs = self.db.load_messages(&sid)?;
        let user_msg = ChatMessage {
            id: format!("u-{}", uuid::Uuid::new_v4()),
            role: "USER".to_string(),
            text: text.clone(),
            thought: String::new(),
            attachments: attachments.clone(),
            tools: Vec::new(),
            plan: Vec::new(),
            streaming: false,
            timestamp: chrono::Utc::now().timestamp_millis(),
            error: None,
        };
        let seq = msgs.len() as i64;
        msgs.push(user_msg.clone());
        self.db.upsert_message(&sid, seq, &user_msg)?;

        if session.title.trim().is_empty() {
            session.title = text
                .trim()
                .lines()
                .next()
                .or_else(|| attachments.first().map(|a| a.name.as_str()))
                .unwrap_or("Untitled")
                .chars()
                .take(48)
                .collect();
        }
        session.updated_at = chrono::Utc::now().timestamp_millis();
        self.db.update_session(&session)?;

        let (run, cancel_rx, steering_rx) = SessionRun::new(sid.clone(), msgs);
        self.runs.lock().await.insert(sid.clone(), Arc::clone(&run));

        if self.active_session_id.lock().await.as_deref() == Some(sid.as_str()) {
            let _ = self.events.send(json!({ "type": "turn_start" }));
        }
        self.broadcast_state().await;

        let engine = Arc::clone(self);
        let run_params = RunParams {
            paths: self.paths.clone(),
            db: Arc::clone(&self.db),
            mcp: Arc::clone(&self.mcp),
            device_bridge: Arc::clone(&self.device_bridge),
            infinite_acp: Arc::clone(&self.infinite_acp),
            agy_acp: Arc::clone(&self.agy_acp),
            http: self.http.clone(),
            events: self.events.clone(),
            active_session_id: Arc::clone(&self.active_session_id),
            auto_approve: Arc::clone(&self.auto_approve),
            session,
            run: Arc::clone(&run),
            cancel_rx,
            steering_rx,
        };

        tokio::spawn(async move {
            let mut next_params = Some(run_params);
            while let Some(current) = next_params.take() {
                let res = run_agent_turn(current).await;
                engine.runs.lock().await.remove(&sid);

                let err_msg = res.err();
                if engine.active_session_id.lock().await.as_deref() == Some(sid.as_str()) {
                    let _ = engine.events.send(json!({
                        "type": "turn_end",
                        "error": err_msg
                    }));
                }
                engine.broadcast_state().await;

                // Drain next queued prompt cleanly without recursive async boxing
                if err_msg.is_none() {
                    if let Ok(Some(queued)) = engine.db.pop_queued_prompt(&sid) {
                        if let Ok(Some(prep)) = engine
                            .prepare_queued_turn(&sid, queued.text, queued.attachments)
                            .await
                        {
                            next_params = Some(prep);
                        }
                    }
                }
            }
        });

        Ok(())
    }

    async fn prepare_queued_turn(
        &self,
        sid: &str,
        text: String,
        attachments: Vec<AttachmentRef>,
    ) -> Result<Option<RunParams>, String> {
        let Some(mut session) = self.db.get_session(sid)? else {
            return Ok(None);
        };
        let store = load_effective_providers(&self.paths);
        if resolve_target(&store, &session.model_ref).is_none() {
            let def = default_model_ref(&store);
            if def.is_empty() {
                return Ok(None);
            }
            session.model_ref = def;
        }
        let mut msgs = self.db.load_messages(sid)?;
        let user_msg = ChatMessage {
            id: format!("u-{}", uuid::Uuid::new_v4()),
            role: "USER".to_string(),
            text,
            thought: String::new(),
            attachments,
            tools: Vec::new(),
            plan: Vec::new(),
            streaming: false,
            timestamp: chrono::Utc::now().timestamp_millis(),
            error: None,
        };
        let seq = msgs.len() as i64;
        msgs.push(user_msg.clone());
        self.db.upsert_message(sid, seq, &user_msg)?;
        session.updated_at = chrono::Utc::now().timestamp_millis();
        self.db.update_session(&session)?;

        let (run, cancel_rx, steering_rx) = SessionRun::new(sid.to_string(), msgs);
        self.runs.lock().await.insert(sid.to_string(), Arc::clone(&run));
        if self.active_session_id.lock().await.as_deref() == Some(sid) {
            let _ = self.events.send(json!({ "type": "turn_start" }));
        }
        self.broadcast_state().await;

        Ok(Some(RunParams {
            paths: self.paths.clone(),
            db: Arc::clone(&self.db),
            mcp: Arc::clone(&self.mcp),
            device_bridge: Arc::clone(&self.device_bridge),
            infinite_acp: Arc::clone(&self.infinite_acp),
            agy_acp: Arc::clone(&self.agy_acp),
            http: self.http.clone(),
            events: self.events.clone(),
            active_session_id: Arc::clone(&self.active_session_id),
            auto_approve: Arc::clone(&self.auto_approve),
            session,
            run,
            cancel_rx,
            steering_rx,
        }))
    }

    async fn run_side_question(self: &Arc<Self>, sid: &str, question: String) -> Result<(), String> {
        let session = self
            .db
            .get_session(sid)?
            .ok_or_else(|| "Session not found".to_string())?;
        let store = load_effective_providers(&self.paths);
        let target = resolve_target(&store, &session.model_ref)
            .ok_or_else(|| "No API provider configured for /btw".to_string())?;

        let cwd_path = PathBuf::from(&session.cwd);
        let sys = format!(
            "{}\n\n## Side Question Mode (/btw)\nAnswer the user's side question concisely using existing context. Do not mutate files or claim edits.",
            build_system_prompt(&self.paths, &self.db, &session, &cwd_path, &question, true)
        );
        let req = LlmRequest {
            model: target.model.clone(),
            system_prompt: sys,
            messages: vec![LlmMessage::User {
                parts: vec![LlmContentPart::Text(question.clone())],
            }],
            tools: Vec::new(),
            thinking: ThinkingLevel::Low,
            max_tokens: 2048,
        };
        let (_cancel_tx, cancel_rx) = watch::channel(false);
        let outcome = stream_with_resilience(
            &self.http,
            &store,
            &target.model_ref,
            &req,
            Duration::from_secs(60),
            cancel_rx,
            |_| {},
        )
        .await
        .map_err(|e| e.message())?;

        let answer = format!("**[Side /btw]**\n{}", outcome.text.trim());
        self.append_instant_exchange(sid, &format!("/btw {question}"), &answer)
            .await?;
        self.broadcast_state().await;
        Ok(())
    }

    pub async fn improve_prompt(&self, draft: &str, mode: Option<&str>) -> Result<String, String> {
        let trimmed = draft.trim();
        if trimmed.is_empty() {
            return Err("Prompt draft is empty".to_string());
        }
        let store = load_effective_providers(&self.paths);
        let active_model = {
            let sid = self.active_session_id.lock().await.clone();
            sid.and_then(|id| self.db.get_session(&id).ok().flatten())
                .map(|s| s.model_ref)
                .filter(|m| !m.is_empty())
                .unwrap_or_else(|| default_model_ref(&store))
        };
        let target = resolve_target(&store, &active_model)
            .ok_or_else(|| "No API provider configured to improve prompt".to_string())?;

        let mode_hint = match mode.unwrap_or("code") {
            "chat" => "conversational chat",
            "plan" => "read-only architecture planning",
            _ => "software engineering and coding",
        };
        let req = LlmRequest {
            model: target.model.clone(),
            system_prompt: format!(
                "You rewrite rough user prompts into clearer, more specific, directly actionable prompts for a {mode_hint} assistant.\n\
                 Rules:\n\
                 - Keep the exact same language as the user's draft (e.g., Indonesian stays Indonesian, English stays English).\n\
                 - Preserve all technical details, filenames, errors, and intent without inventing requirements.\n\
                 - Return ONLY the improved prompt text. No preamble, no quotes, no explanation."
            ),
            messages: vec![LlmMessage::User {
                parts: vec![LlmContentPart::Text(trimmed.to_string())],
            }],
            tools: Vec::new(),
            thinking: ThinkingLevel::Off,
            max_tokens: 1024,
        };
        let (_cancel_tx, cancel_rx) = watch::channel(false);
        let outcome = stream_with_resilience(
            &self.http,
            &store,
            &target.model_ref,
            &req,
            Duration::from_secs(45),
            cancel_rx,
            |_| {},
        )
        .await
        .map_err(|e| e.message())?;

        let improved = outcome.text.trim().trim_matches('"').trim().to_string();
        if improved.is_empty() {
            Ok(trimmed.to_string())
        } else {
            Ok(improved)
        }
    }

    async fn try_handle_slash_command(
        &self,
        sid: &str,
        trimmed: &str,
    ) -> Result<Option<String>, String> {
        let mut parts = trimmed.splitn(2, char::is_whitespace);
        let cmd = parts.next().unwrap_or("").to_ascii_lowercase();
        let arg = parts.next().unwrap_or("").trim();

        let mut session = self
            .db
            .get_session(sid)?
            .ok_or_else(|| "Session not found".to_string())?;

        match cmd.as_str() {
            "/plan" => {
                session.mode = "plan".to_string();
                self.db.update_session(&session)?;
                Ok(Some(
                    "Switched to **Plan mode** (read-only tools). Ask for a plan, or run `/code` when ready to execute."
                        .to_string(),
                ))
            }
            "/code" | "/act" => {
                session.mode = "code".to_string();
                self.db.update_session(&session)?;
                Ok(Some(
                    "Switched to **Code mode** (full file, patch, git & shell tools enabled)."
                        .to_string(),
                ))
            }
            "/chat" => {
                session.mode = "chat".to_string();
                self.db.update_session(&session)?;
                Ok(Some(
                    "Switched to **Chat mode** (fast conversation without repo or shell tools)."
                        .to_string(),
                ))
            }
            "/caveman" => {
                let next = match arg.to_ascii_lowercase().as_str() {
                    "off" | "0" | "none" => "off",
                    "lite" | "light" => "lite",
                    "ultra" | "max" => "ultra",
                    "" | "on" | "full" => "full",
                    _ => {
                        return Err("Usage: /caveman [off|lite|full|ultra]".to_string());
                    }
                };
                let mut prefs = load_daemon_prefs(&self.paths);
                prefs.last_config.insert("caveman".to_string(), next.to_string());
                let _ = save_daemon_prefs(&self.paths, &prefs);
                Ok(Some(format!(
                    "Token-saving Caveman style set to **{next}**."
                )))
            }
            "/autocompact" => {
                if arg.is_empty() || arg.eq_ignore_ascii_case("default") {
                    session.auto_compact_tokens = None;
                    self.db.update_session(&session)?;
                    Ok(Some(
                        "Auto-compact threshold reset to **default (80% of context window)**."
                            .to_string(),
                    ))
                } else {
                    let parsed = parse_token_shorthand(arg)
                        .ok_or_else(|| "Usage: /autocompact <tokens e.g. 80k | default>".to_string())?;
                    session.auto_compact_tokens = Some(parsed.max(16_000));
                    self.db.update_session(&session)?;
                    Ok(Some(format!(
                        "Auto-compact threshold for this chat set to **{} tokens**.",
                        parsed.max(16_000)
                    )))
                }
            }
            "/compact" => {
                let reply = if self.compact_now(sid).await? {
                    "Compacted older messages into the session summary (visible chat history preserved)."
                } else {
                    "Nothing to compact yet."
                };
                Ok(Some(reply.to_string()))
            }
            "/checkpoints" => {
                let list = self.db.list_checkpoints(sid, None, 25)?;
                if list.is_empty() {
                    Ok(Some("No file checkpoints recorded in this session yet.".to_string()))
                } else {
                    let lines: Vec<String> = list
                        .iter()
                        .map(|c| {
                            format!(
                                "- `{}` — `{}` (+{}/-{})",
                                c.id, c.file_path, c.added_lines, c.deleted_lines
                            )
                        })
                        .collect();
                    Ok(Some(format!(
                        "**Session File Checkpoints ({})**\n{}\n\nRun `/rewind <id>` or `/rewind last` to restore.",
                        list.len(),
                        lines.join("\n")
                    )))
                }
            }
            "/rewind" => {
                let target_id = if arg.is_empty() || arg.eq_ignore_ascii_case("last") {
                    self.db
                        .list_checkpoints(sid, None, 1)?
                        .into_iter()
                        .next()
                        .map(|c| c.id)
                        .ok_or_else(|| "No checkpoints available to rewind.".to_string())?
                } else {
                    arg.to_string()
                };
                let msg = self.rewind_checkpoint(&target_id).await?;
                Ok(Some(msg))
            }
            "/clear" => {
                self.db.clear_messages(sid)?;
                session.summary.clear();
                session.context_used = 0;
                self.db.update_session(&session)?;
                Ok(Some("Cleared conversation context for this session.".to_string()))
            }
            "/cost" => {
                let s = self.db.get_usage_summary(Some(sid))?;
                let g = self.db.get_usage_summary(None)?;
                let cache_pct = if s.input_tokens > 0 {
                    (s.cache_read_tokens as f64 / s.input_tokens as f64) * 100.0
                } else {
                    0.0
                };
                Ok(Some(format!(
                    "**Sevensins Token & Performance Metrics**\n\
                     - This session: {} turns · {} in / {} out · cache hit {:.1}% · avg {:.1} tok/s · avg TTFT {} ms\n\
                     - Lifetime (all native sessions): {} turns · {} in / {} out · {} cached",
                    s.turns,
                    s.input_tokens,
                    s.output_tokens,
                    cache_pct,
                    s.avg_tokens_per_sec,
                    s.avg_first_token_ms,
                    g.turns,
                    g.input_tokens,
                    g.output_tokens,
                    g.cache_read_tokens
                )))
            }
            "/map" => {
                let ws = PathBuf::from(&session.cwd);
                let target = if arg.is_empty() {
                    ws.clone()
                } else {
                    ws.join(arg)
                };
                let map = build_repo_map(&target, &ws, 8000);
                if map.trim().is_empty() {
                    Ok(Some("No supported source files indexed in this path.".to_string()))
                } else {
                    Ok(Some(format!("**Workspace Repo Map**\n```\n{map}\n```")))
                }
            }
            "/mcp" => {
                let ws = PathBuf::from(&session.cwd);
                if arg.eq_ignore_ascii_case("reload") {
                    self.mcp.reload(Some(&ws)).await;
                } else {
                    self.mcp.ensure_loaded(Some(&ws)).await;
                }
                let report = self.mcp.status_report().await;
                let servers = report["connected_servers"]
                    .as_array()
                    .map(|a| a.len())
                    .unwrap_or(0);
                let tools = self.mcp.discovered_tools().await;
                let mut out = format!(
                    "**Native MCP Hub** ({servers} connected server(s), {} tool(s))\n",
                    tools.len()
                );
                for t in tools.iter().take(40) {
                    out.push_str(&format!("- `{}` — {}\n", t.qualified_name, t.description));
                }
                if let Some(errs) = report["errors"].as_object() {
                    if !errs.is_empty() {
                        out.push_str("\nConnection errors:\n");
                        for (k, v) in errs {
                            out.push_str(&format!("- `{k}`: {}\n", v.as_str().unwrap_or("")));
                        }
                    }
                }
                out.push_str("\nRun `/mcp reload` after editing MCP servers.");
                Ok(Some(out))
            }
            "/skills" => {
                let ws = PathBuf::from(&session.cwd);
                let list = hooks::list_available_skills(&self.paths, &ws);
                if list.is_empty() {
                    Ok(Some("No skills found in `.agents/skills`, `~/.sevensins/skills`, or `~/.agents/skills`.".to_string()))
                } else {
                    let lines: Vec<String> = list
                        .iter()
                        .map(|s| format!("- `{}` ({}) — {}", s.name, s.source, s.description))
                        .collect();
                    Ok(Some(format!("**Available Skills ({})**\n{}", list.len(), lines.join("\n"))))
                }
            }
            "/init" => {
                let ws = PathBuf::from(&session.cwd);
                let target = ws.join("AGENTS.md");
                if target.exists() {
                    Ok(Some(format!("`{}` already exists. Edit it directly or ask Sevensins to update it.", target.display())))
                } else {
                    let repo_map = build_repo_map(&ws, &ws, 3000);
                    let content = format!(
                        "# AGENTS.md\n\n\
                         ## Workspace\n- Root: `{}`\n\n\
                         ## Working Rules\n\
                         - Read relevant files before editing.\n\
                         - Run tests/build verification before reporting completion.\n\
                         - Keep edits focused and preserve existing project conventions.\n\n\
                         ## Initial Repo Map\n```\n{}\n```\n",
                        ws.display(),
                        if repo_map.trim().is_empty() { "(empty workspace)" } else { repo_map.trim() }
                    );
                    crate::config::atomic_write(&target, content.as_bytes(), 0o644)
                        .map_err(|e| format!("Failed writing AGENTS.md: {e}"))?;
                    Ok(Some(format!("Created `{}` with initial workspace map.", target.display())))
                }
            }
            "/schedule" => {
                let list = self.db.list_automations()?;
                if list.is_empty() {
                    Ok(Some("No scheduled automations yet. Ask the agent to create one (via the `automation` tool) or use `/api/engine/automations`.".to_string()))
                } else {
                    let lines: Vec<String> = list
                        .iter()
                        .map(|a| {
                            format!(
                                "- `{}` **{}** ({} `{}`) · enabled={} · runs={} · last={}",
                                a.id, a.name, a.schedule_kind, a.schedule_value, a.enabled, a.run_count, a.last_status
                            )
                        })
                        .collect();
                    Ok(Some(format!("**Scheduled Automations ({})**\n{}", list.len(), lines.join("\n"))))
                }
            }
            "/debug" => {
                let rows = self.db.list_recent_usage(12)?;
                let bridge_n = self.device_bridge.connected_count();
                let mut lines = vec![format!(
                    "**Native Engine Request & Bridge Debug**\n- Android Reverse-RPC Bridge: {} client(s) connected",
                    bridge_n
                )];
                if rows.is_empty() {
                    lines.push("- No LLM requests recorded yet.".to_string());
                } else {
                    for r in rows {
                        lines.push(format!(
                            "- `{}/{}` | {} in / {} out (cache {}) | {}ms (TTFT {}ms) | {}",
                            r.provider_id,
                            r.model_id,
                            r.input_tokens,
                            r.output_tokens,
                            r.cache_read_tokens,
                            r.duration_ms,
                            r.first_token_ms,
                            r.status
                        ));
                    }
                }
                Ok(Some(lines.join("\n")))
            }
            "/doctor" => Ok(Some(self.run_doctor(&session).await)),
            _ => Ok(None),
        }
    }

    // -----------------------------------------------------------------------
    // Autonomous Goal Lifecycle (start / stop / resume / loop)
    // -----------------------------------------------------------------------

    pub async fn get_goal(&self, session_id: Option<&str>) -> Result<Option<GoalSummary>, String> {
        let sid = match session_id {
            Some(s) if !s.trim().is_empty() => s.to_string(),
            _ => {
                let active = self.active_session_id.lock().await.clone();
                match active {
                    Some(s) => s,
                    None => return Ok(None),
                }
            }
        };
        Ok(self
            .db
            .latest_goal_for_session(&sid)?
            .map(|g| GoalSummary::from(&g)))
    }

    pub async fn start_goal(
        self: &Arc<Self>,
        session_id: Option<&str>,
        spec: GoalStartSpec,
    ) -> Result<GoalSummary, String> {
        if spec.objective.trim().is_empty() {
            return Err("Goal objective is required".to_string());
        }
        let sid = match session_id {
            Some(s) if !s.trim().is_empty() => s.to_string(),
            _ => self.ensure_active_session(None).await?,
        };
        if self.goal_cancels.lock().await.contains_key(&sid) {
            return Err("A goal is already running in this session. Stop it first.".to_string());
        }
        let now = chrono::Utc::now().timestamp_millis();
        let goal = GoalRecord {
            id: format!("goal-{}", &uuid::Uuid::new_v4().to_string()[..10]),
            session_id: sid.clone(),
            objective: spec.objective.trim().to_string(),
            verify_command: spec.verify_command.trim().to_string(),
            max_turns: spec.max_turns.clamp(1, 50),
            turns_used: 0,
            max_tokens: spec.max_tokens,
            tokens_used: 0,
            max_minutes: spec.max_minutes,
            keep_improving: spec.keep_improving,
            status: "running".to_string(),
            wait_until_ms: None,
            wait_attempt: 0,
            last_check_output: String::new(),
            started_at: now,
            updated_at: now,
        };
        self.db.upsert_goal(&goal)?;
        let summary = GoalSummary::from(&goal);
        self.spawn_goal_driver(goal).await;
        Ok(summary)
    }

    pub async fn stop_goal(&self, session_id: Option<&str>) -> Result<(), String> {
        let sid = match session_id {
            Some(s) if !s.trim().is_empty() => s.to_string(),
            _ => self
                .active_session_id
                .lock()
                .await
                .clone()
                .ok_or_else(|| "No active session".to_string())?,
        };
        let gc = self.goal_cancels.lock().await.remove(&sid);
        if let Some(gc) = gc {
            let _ = gc.send(true);
        }
        let run = self.runs.lock().await.get(&sid).cloned();
        if let Some(run) = run {
            run.cancel();
        }
        if let Some(mut g) = self.db.latest_goal_for_session(&sid)? {
            if g.status == "running" || g.status == "waiting_quota" {
                save_goal_status(&self.db, &mut g, "stopped", None, None);
            }
        }
        self.broadcast_state().await;
        Ok(())
    }

    pub async fn resume_goal(
        self: &Arc<Self>,
        session_id: Option<&str>,
    ) -> Result<GoalSummary, String> {
        let sid = match session_id {
            Some(s) if !s.trim().is_empty() => s.to_string(),
            _ => self
                .active_session_id
                .lock()
                .await
                .clone()
                .ok_or_else(|| "No active session".to_string())?,
        };
        if self.goal_cancels.lock().await.contains_key(&sid) {
            return Err("Goal is already running.".to_string());
        }
        let mut goal = self
            .db
            .latest_goal_for_session(&sid)?
            .ok_or_else(|| "No previous goal found in this session.".to_string())?;
        if goal.status == "completed" {
            return Err("Latest goal is already completed.".to_string());
        }
        // Reset start window on resume if time budget had elapsed so user can continue
        if goal.turns_used >= goal.max_turns {
            goal.max_turns = goal.turns_used + 5;
        }
        goal.status = "running".to_string();
        goal.wait_until_ms = None;
        goal.updated_at = chrono::Utc::now().timestamp_millis();
        self.db.upsert_goal(&goal)?;
        let summary = GoalSummary::from(&goal);
        self.spawn_goal_driver(goal).await;
        Ok(summary)
    }

    async fn spawn_goal_driver(self: &Arc<Self>, mut goal: GoalRecord) {
        let sid = goal.session_id.clone();
        let (gcancel_tx, mut gcancel_rx) = watch::channel(false);
        self.goal_cancels
            .lock()
            .await
            .insert(sid.clone(), gcancel_tx);
        self.broadcast_state().await;

        let engine = Arc::clone(self);
        tokio::spawn(async move {
            let mut prev_feedback: Option<String> = if goal.last_check_output.is_empty() {
                None
            } else {
                Some(goal.last_check_output.clone())
            };

            loop {
                if *gcancel_rx.borrow() {
                    save_goal_status(&engine.db, &mut goal, "stopped", None, None);
                    break;
                }
                let now = chrono::Utc::now().timestamp_millis();
                if let Some(reason) = check_goal_budget(&goal, now) {
                    save_goal_status(&engine.db, &mut goal, "paused", None, Some(reason.clone()));
                    let _ = engine
                        .append_instant_exchange(
                            &sid,
                            "[Goal Budget]",
                            &format!("**Goal paused:** {reason}\nRun `/goal resume` to continue with extra turns."),
                        )
                        .await;
                    break;
                }

                let prompt = build_goal_turn_prompt(&goal, prev_feedback.as_deref());
                let prep = match engine.prepare_queued_turn(&sid, prompt, Vec::new()).await {
                    Ok(Some(p)) => p,
                    Ok(None) => {
                        save_goal_status(
                            &engine.db,
                            &mut goal,
                            "failed",
                            None,
                            Some("No enabled provider/model configured.".into()),
                        );
                        break;
                    }
                    Err(e) => {
                        save_goal_status(&engine.db, &mut goal, "failed", None, Some(e));
                        break;
                    }
                };

                let tokens_before = prep.session.total_input_tokens + prep.session.total_output_tokens;
                let cwd_path = PathBuf::from(&prep.session.cwd);
                let model_ref = prep.session.model_ref.clone();
                let res = run_agent_turn(prep).await;
                engine.runs.lock().await.remove(&sid);

                match res {
                    Err(err_msg) => {
                        if *gcancel_rx.borrow() || err_msg == "Cancelled" {
                            save_goal_status(&engine.db, &mut goal, "stopped", None, None);
                            break;
                        }
                        if is_waitable_quota_error(&err_msg) {
                            if let Some(delay_secs) = quota_wait_delay_secs(goal.wait_attempt) {
                                goal.wait_attempt += 1;
                                let wake_ms = chrono::Utc::now().timestamp_millis() + (delay_secs as i64 * 1000);
                                save_goal_status(
                                    &engine.db,
                                    &mut goal,
                                    "waiting_quota",
                                    Some(wake_ms),
                                    Some(format!("Quota limit hit ({err_msg}). Auto-resuming in {} min.", delay_secs / 60)),
                                );
                                engine.broadcast_state().await;
                                let sleep = tokio::time::sleep(Duration::from_secs(delay_secs));
                                tokio::select! {
                                    biased;
                                    _ = gcancel_rx.changed() => {
                                        if *gcancel_rx.borrow() {
                                            save_goal_status(&engine.db, &mut goal, "stopped", None, None);
                                            break;
                                        }
                                    }
                                    _ = sleep => {}
                                }
                                save_goal_status(&engine.db, &mut goal, "running", None, None);
                                engine.broadcast_state().await;
                                continue; // retry same turn without incrementing turns_used
                            }
                        }
                        save_goal_status(&engine.db, &mut goal, "failed", None, Some(err_msg));
                        break;
                    }
                    Ok(updated_session) => {
                        goal.wait_attempt = 0;
                        goal.turns_used += 1;
                        let tokens_after =
                            updated_session.total_input_tokens + updated_session.total_output_tokens;
                        goal.tokens_used = goal
                            .tokens_used
                            .saturating_add(tokens_after.saturating_sub(tokens_before));
                        goal.updated_at = chrono::Utc::now().timestamp_millis();
                        let _ = engine.db.upsert_goal(&goal);

                        // Independent verification step
                        let verify_res = if !goal.verify_command.is_empty() {
                            run_goal_shell_check(&cwd_path, &goal.verify_command, gcancel_rx.clone()).await
                        } else {
                            let last_text = engine
                                .db
                                .load_messages(&sid)
                                .ok()
                                .and_then(|ms| {
                                    ms.into_iter()
                                        .rev()
                                        .find(|m| m.role == "ASSISTANT")
                                        .map(|m| m.text)
                                })
                                .unwrap_or_default();
                            run_goal_llm_verifier(
                                &engine.paths,
                                &engine.http,
                                &model_ref,
                                &goal.objective,
                                &last_text,
                                gcancel_rx.clone(),
                            )
                            .await
                        };

                        match verify_res {
                            Ok((true, check_out)) => {
                                if goal.keep_improving && goal.turns_used < goal.max_turns {
                                    prev_feedback = Some(format!(
                                        "Verification passed:\n{check_out}\nKeep improving if meaningful enhancements remain."
                                    ));
                                    save_goal_status(&engine.db, &mut goal, "running", None, Some(check_out));
                                    engine.broadcast_state().await;
                                    continue;
                                }
                                save_goal_status(
                                    &engine.db,
                                    &mut goal,
                                    "completed",
                                    None,
                                    Some(check_out.clone()),
                                );
                                let _ = engine
                                    .append_instant_exchange(
                                        &sid,
                                        "[Goal Verified]",
                                        &format!(
                                            "**Goal completed in {}/{} turns.**\n```\n{}\n```",
                                            goal.turns_used,
                                            goal.max_turns,
                                            check_out.chars().take(1200).collect::<String>()
                                        ),
                                    )
                                    .await;
                                break;
                            }
                            Ok((false, check_out)) => {
                                prev_feedback = Some(check_out.clone());
                                save_goal_status(&engine.db, &mut goal, "running", None, Some(check_out));
                                engine.broadcast_state().await;
                            }
                            Err(e) => {
                                let st = if e == "Cancelled" { "stopped" } else { "failed" };
                                save_goal_status(&engine.db, &mut goal, st, None, Some(e));
                                break;
                            }
                        }
                    }
                }
            }

            engine.goal_cancels.lock().await.remove(&sid);
            if engine.active_session_id.lock().await.as_deref() == Some(sid.as_str()) {
                let _ = engine.events.send(json!({ "type": "turn_end", "error": Value::Null }));
            }
            engine.broadcast_state().await;
        });
    }

    // -----------------------------------------------------------------------
    // Context & Usage Inspection / Editing
    // -----------------------------------------------------------------------

    pub async fn get_session_context(&self, session_id: Option<&str>) -> Result<Value, String> {
        let sid = match session_id {
            Some(s) if !s.trim().is_empty() => s.to_string(),
            _ => self
                .active_session_id
                .lock()
                .await
                .clone()
                .ok_or_else(|| "No active session".to_string())?,
        };
        let rec = self
            .db
            .get_session(&sid)?
            .ok_or_else(|| "Session not found".to_string())?;
        let usage = self.db.get_usage_summary(Some(&sid))?;
        let checkpoints = self.db.list_checkpoints(&sid, None, 100)?.len();
        let queue = self.db.list_queued_prompts(&sid)?.len();
        let goal = self
            .db
            .latest_goal_for_session(&sid)?
            .map(|g| GoalSummary::from(&g));
        Ok(json!({
            "session_id": rec.id,
            "summary": rec.summary,
            "pinned_instructions": rec.pinned_instructions,
            "auto_compact_tokens": rec.auto_compact_tokens,
            "context_used": rec.context_used,
            "context_size": rec.context_size,
            "model_ref": rec.model_ref,
            "plan_model_ref": rec.plan_model_ref,
            "subagent_model_ref": rec.subagent_model_ref,
            "usage": usage,
            "checkpoints_count": checkpoints,
            "queue_count": queue,
            "active_goal": goal
        }))
    }

    pub async fn update_session_context(
        &self,
        session_id: Option<&str>,
        summary: Option<String>,
        pinned_instructions: Option<String>,
        auto_compact_tokens: Option<Option<u64>>,
    ) -> Result<(), String> {
        let sid = match session_id {
            Some(s) if !s.trim().is_empty() => s.to_string(),
            _ => self
                .active_session_id
                .lock()
                .await
                .clone()
                .ok_or_else(|| "No active session".to_string())?,
        };
        let mut rec = self
            .db
            .get_session(&sid)?
            .ok_or_else(|| "Session not found".to_string())?;
        if let Some(s) = summary {
            rec.summary = s;
        }
        if let Some(p) = pinned_instructions {
            rec.pinned_instructions = p;
        }
        if let Some(ac) = auto_compact_tokens {
            rec.auto_compact_tokens = ac.map(|v| v.max(16_000));
        }
        rec.updated_at = chrono::Utc::now().timestamp_millis();
        self.db.update_session(&rec)?;
        self.broadcast_state().await;
        Ok(())
    }

    pub async fn get_usage_stats(&self, session_id: Option<&str>) -> Result<(UsageSummary, UsageSummary), String> {
        let sid = match session_id {
            Some(s) if !s.trim().is_empty() => Some(s.to_string()),
            _ => self.active_session_id.lock().await.clone(),
        };
        let session_usage = if let Some(ref id) = sid {
            self.db.get_usage_summary(Some(id))?
        } else {
            UsageSummary::default()
        };
        let global_usage = self.db.get_usage_summary(None)?;
        Ok((session_usage, global_usage))
    }

    /// Execute a single turn synchronously and return the final assistant reply
    /// (used by the Cron Scheduler and Telegram Remote Control Bot).
    pub async fn run_prompt_and_wait(
        self: &Arc<Self>,
        text: String,
        cwd_override: Option<String>,
    ) -> Result<String, String> {
        let sid = self.ensure_active_session(cwd_override).await?;
        if self.runs.lock().await.contains_key(&sid) {
            return Err("Session is currently busy with another run.".to_string());
        }
        let trimmed = text.trim();
        if trimmed.starts_with('/') {
            if let Some(reply) = self.try_handle_slash_command(&sid, trimmed).await? {
                self.append_instant_exchange(&sid, trimmed, &reply).await?;
                self.broadcast_state().await;
                return Ok(reply);
            }
        }
        let prep = self
            .prepare_queued_turn(&sid, text, Vec::new())
            .await?
            .ok_or_else(|| "No API provider configured.".to_string())?;
        let res = run_agent_turn(prep).await;
        self.runs.lock().await.remove(&sid);
        self.broadcast_state().await;
        res?;
        let reply = self
            .db
            .load_messages(&sid)?
            .into_iter()
            .rev()
            .find(|m| m.role == "ASSISTANT")
            .map(|m| m.text)
            .unwrap_or_default();
        Ok(reply)
    }

    pub async fn execute_automation_job(
        self: &Arc<Self>,
        job: &AutomationRecord,
    ) -> Result<String, String> {
        let sid = if !job.session_id.trim().is_empty()
            && self.db.get_session(&job.session_id)?.is_some()
        {
            job.session_id.clone()
        } else {
            let cwd_opt = (!job.cwd.trim().is_empty()).then(|| job.cwd.clone());
            self.new_session(cwd_opt).await?
        };
        if self.runs.lock().await.contains_key(&sid) {
            return Err("Target session was busy; skipped this occurrence.".to_string());
        }
        let prompt = format!("[Scheduled Automation: {}]\n{}", job.name, job.prompt);
        let prep = self
            .prepare_queued_turn(&sid, prompt, Vec::new())
            .await?
            .ok_or_else(|| "No API provider configured.".to_string())?;
        let res = run_agent_turn(prep).await;
        self.runs.lock().await.remove(&sid);
        self.broadcast_state().await;
        res?;
        let reply = self
            .db
            .load_messages(&sid)?
            .into_iter()
            .rev()
            .find(|m| m.role == "ASSISTANT")
            .map(|m| m.text)
            .unwrap_or_default();
        Ok(reply)
    }

    async fn append_instant_exchange(
        &self,
        sid: &str,
        user_text: &str,
        assistant_text: &str,
    ) -> Result<String, String> {
        let msgs = self.db.load_messages(sid)?;
        let base_seq = msgs.len() as i64;
        let now = chrono::Utc::now().timestamp_millis();
        let u = ChatMessage {
            id: format!("u-{}", uuid::Uuid::new_v4()),
            role: "USER".to_string(),
            text: user_text.to_string(),
            thought: String::new(),
            attachments: Vec::new(),
            tools: Vec::new(),
            plan: Vec::new(),
            streaming: false,
            timestamp: now,
            error: None,
        };
        let a = ChatMessage {
            id: format!("a-{}", uuid::Uuid::new_v4()),
            role: "ASSISTANT".to_string(),
            text: assistant_text.to_string(),
            thought: String::new(),
            attachments: Vec::new(),
            tools: Vec::new(),
            plan: Vec::new(),
            streaming: false,
            timestamp: now + 1,
            error: None,
        };
        self.db.upsert_message(sid, base_seq, &u)?;
        self.db.upsert_message(sid, base_seq + 1, &a)?;
        let reply_id = a.id.clone();
        let run = self.runs.lock().await.get(sid).cloned();
        if let Some(run) = run {
            let mut live = run.live_messages.lock().await;
            live.push(u);
            live.push(a);
        }
        Ok(reply_id)
    }

    /// Posts `/compact` with a status reply right away, then summarizes in the
    /// background so the chat does not look frozen.
    async fn start_compaction(self: &Arc<Self>, sid: String, command: &str) -> Result<(), String> {
        if !self.compacting.lock().await.insert(sid.clone()) {
            return Err("Compaction is already running".to_string());
        }
        let posted = self
            .append_instant_exchange(&sid, command, "")
            .await;
        let reply_id = match posted {
            Ok(id) => id,
            Err(e) => {
                self.compacting.lock().await.remove(&sid);
                return Err(e);
            }
        };
        let running = summarize::compaction_card(&reply_id, "in_progress", "Compacting context", "");
        if let Err(e) = self.set_message_tool(&sid, &reply_id, running).await {
            tracing::warn!("Could not post compaction card: {e}");
        }
        self.broadcast_state().await;

        let engine = Arc::clone(self);
        tokio::spawn(async move {
            let (status, title, summary) = match engine.compact_now(&sid).await {
                Ok(true) => {
                    let summary = engine.db.get_session(&sid).ok().flatten().map(|r| r.summary);
                    ("completed", "Context compacted", summary.unwrap_or_default())
                }
                Ok(false) => ("completed", "Nothing to compact yet", String::new()),
                Err(e) => ("failed", "Compaction failed", e),
            };
            let card = summarize::compaction_card(&reply_id, status, title, &summary);
            if let Err(e) = engine.set_message_tool(&sid, &reply_id, card).await {
                tracing::warn!("Could not post compaction result: {e}");
            }
            engine.compacting.lock().await.remove(&sid);
            engine.broadcast_state().await;
        });
        Ok(())
    }

    async fn compact_now(&self, sid: &str) -> Result<bool, String> {
        let mut session = self
            .db
            .get_session(sid)?
            .ok_or_else(|| "Session not found".to_string())?;
        let ui_msgs = self.db.load_messages(sid)?;
        let transcripts = self.db.load_transcripts(sid)?;
        let store = load_effective_providers(&self.paths);
        let model_ref = session.model_ref.clone();
        let (_cancel_tx, cancel_rx) = watch::channel(false);
        let summarizer = summarize::Summarizer {
            http: &self.http,
            store: &store,
            model_ref: &model_ref,
            cancel_rx,
        };
        summarizer
            .compact_session(&self.db, &mut session, &ui_msgs, &transcripts, 0)
            .await
    }

    async fn set_message_tool(&self, sid: &str, id: &str, card: ToolCallState) -> Result<(), String> {
        let mut msgs = self.db.load_messages(sid)?;
        let Some(seq) = msgs.iter().position(|m| m.id == id) else {
            return Ok(());
        };
        msgs[seq].tools = vec![card.clone()];
        self.db.upsert_message(sid, seq as i64, &msgs[seq])?;
        let run = self.runs.lock().await.get(sid).cloned();
        if let Some(run) = run {
            let mut live = run.live_messages.lock().await;
            if let Some(m) = live.iter_mut().find(|m| m.id == id) {
                m.tools = vec![card];
            }
        }
        Ok(())
    }

    async fn run_doctor(&self, session: &NativeSessionRecord) -> String {
        let store = load_effective_providers(&self.paths);
        let enabled_providers = store.providers.iter().filter(|p| p.enabled).count();
        let target = resolve_target(&store, &session.model_ref);
        let check_bin = |name: &str| {
            std::process::Command::new("sh")
                .args(["-c", &format!("command -v {name} >/dev/null 2>&1")])
                .status()
                .is_ok_and(|s| s.success())
        };
        let tools_status: Vec<String> = ["bash", "git", "rg", "fd", "gh", "node", "python3", "cargo"]
            .into_iter()
            .map(|t| format!("`{t}`: {}", if check_bin(t) { "ok" } else { "missing" }))
            .collect();
        let ws_ok = Path::new(&session.cwd).is_dir();
        format!(
            "**Sevensins Native Engine Doctor**\n\
             - Daemon: `sevensinsd v{DAEMON_VERSION}` ({})\n\
             - SQLite WAL DB: `{}` (ok)\n\
             - Workspace: `{}` ({})\n\
             - Enabled API Providers: {} (fallbacks: {})\n\
             - Active Model: `{}`\n\
             - Linux Tools: {}",
            std::env::consts::ARCH,
            self.paths.engine_db_file().display(),
            session.cwd,
            if ws_ok { "ok" } else { "missing" },
            enabled_providers,
            store.fallback_models.len(),
            target.map(|t| t.model_ref).unwrap_or_else(|| "none".into()),
            tools_status.join(" · ")
        )
    }
}

fn default_model_ref(store: &ProvidersStore) -> String {
    let enabled: Vec<_> = store.providers.iter().filter(|p| p.enabled).collect();
    let chosen = store
        .active_provider_id
        .as_deref()
        .and_then(|id| enabled.iter().copied().find(|p| p.id == id))
        .or_else(|| enabled.first().copied());
    let Some(p) = chosen else {
        return String::new();
    };
    let model = if !p.default_model.trim().is_empty() {
        p.default_model.trim()
    } else if let Some(first) = p.models.iter().find(|m| !m.trim().is_empty()) {
        first.trim()
    } else {
        return String::new();
    };
    format!("{}/{model}", provider_prefix(&p.id))
}

fn resolve_thinking_options(
    paths: &DaemonPaths,
    model_ref: &str,
    api_mode: Option<crate::providers::ApiMode>,
) -> Vec<(&'static str, &'static str, &'static str)> {
    if let Some(efforts) = crate::agy::agy_model_efforts(paths, model_ref) {
        if efforts.is_empty() {
            return vec![("off", "Default", "Model default reasoning")];
        }
        return efforts
            .into_iter()
            .filter_map(|e| match e.as_str() {
                "low" => Some(("low", "Low", "Light reasoning for fast tasks")),
                "medium" => Some(("medium", "Medium", "Balanced reasoning depth")),
                "high" => Some(("high", "High", "Deep reasoning for complex tasks")),
                "xhigh" => Some(("xhigh", "XHigh", "Extended high reasoning effort")),
                "max" => Some(("max", "Max", "Maximum reasoning budget")),
                _ => None,
            })
            .collect();
    }
    thinking_options_for_model(model_ref, api_mode)
}

fn build_config_options(
    paths: &DaemonPaths,
    store: &ProvidersStore,
    current_model: &str,
    current_plan_model: &str,
    current_subagent_model: &str,
    current_thinking: &str,
    current_mode: &str,
    current_perm: &str,
    current_caveman: &str,
) -> Vec<Value> {
    let mut model_opts = Vec::new();
    for p in store.providers.iter().filter(|p| p.enabled) {
        let prefix = provider_prefix(&p.id);
        let mut ids: Vec<&str> = p
            .models
            .iter()
            .map(|m| m.trim())
            .filter(|m| !m.is_empty())
            .collect();
        if ids.is_empty() && !p.default_model.trim().is_empty() {
            ids.push(p.default_model.trim());
        }
        let mut seen = std::collections::HashSet::new();
        for m in ids {
            if !seen.insert(m) {
                continue;
            }
            let display_name = if prefix == crate::agy::AGY_PROVIDER_ID {
                crate::agy::agy_model_display_name(paths, m)
            } else {
                m.to_string()
            };
            model_opts.push(json!({
                "value": format!("{prefix}/{m}"),
                "name": display_name,
                "description": p.name,
                "providerId": prefix,
                "providerName": p.name
            }));
        }
    }

    let effective_model = if !current_model.is_empty() && resolve_target(store, current_model).is_some() {
        current_model.to_string()
    } else {
        model_opts
            .first()
            .and_then(|v| v["value"].as_str())
            .unwrap_or("")
            .to_string()
    };

    let active_api_mode = resolve_target(store, &effective_model).map(|t| t.provider.api_mode);
    let dynamic_thinking = resolve_thinking_options(paths, &effective_model, active_api_mode);
    let effective_thinking = if dynamic_thinking.iter().any(|(v, _, _)| *v == current_thinking) {
        current_thinking.to_string()
    } else {
        dynamic_thinking
            .iter()
            .find(|(v, _, _)| *v == "medium")
            .or_else(|| dynamic_thinking.last())
            .map(|(v, _, _)| (*v).to_string())
            .unwrap_or_else(|| "off".to_string())
    };
    let thought_opts: Vec<Value> = dynamic_thinking
        .into_iter()
        .map(|(val, label, desc)| {
            json!({
                "value": val,
                "name": label,
                "description": desc
            })
        })
        .collect();

    let mut secondary_model_opts = vec![json!({
        "value": "same",
        "name": "Same as active model",
        "description": "Use the main chat model"
    })];
    secondary_model_opts.extend(model_opts.iter().cloned());

    let effective_plan = if current_plan_model.is_empty() {
        "same"
    } else {
        current_plan_model
    };
    let effective_sub = if current_subagent_model.is_empty() {
        "same"
    } else {
        current_subagent_model
    };

    vec![
        json!({
            "id": "model",
            "name": "Model",
            "category": "model",
            "currentValue": effective_model,
            "options": model_opts
        }),
        json!({
            "id": "thought_level",
            "name": "Thinking",
            "category": "thought_level",
            "currentValue": effective_thinking,
            "options": thought_opts
        }),
        json!({
            "id": "mode",
            "name": "Mode",
            "category": "mode",
            "currentValue": current_mode,
            "options": [
                { "value": "code", "name": "Code", "description": "Full file, patch, git and shell tools" },
                { "value": "chat", "name": "Chat", "description": "Fast conversation without repository or shell tools" },
                { "value": "plan", "name": "Plan", "description": "Read-only exploration and structured planning" }
            ]
        }),
        json!({
            "id": "caveman",
            "name": "Caveman Style",
            "category": "style",
            "currentValue": current_caveman,
            "options": [
                { "value": "off", "name": "Off", "description": "Normal detailed responses" },
                { "value": "lite", "name": "Lite", "description": "Drop pleasantries and filler, stay concise" },
                { "value": "full", "name": "Full", "description": "Terse fragments, ~50% fewer output tokens" },
                { "value": "ultra", "name": "Ultra", "description": "Telegraphic shorthand, minimum tokens" }
            ]
        }),
        json!({
            "id": "permission",
            "name": "Permissions",
            "category": "permission",
            "currentValue": current_perm,
            "options": [
                { "value": "confirm_risky", "name": "Confirm Risky", "description": "Ask before edits and shell commands" },
                { "value": "confirm_all", "name": "Confirm All", "description": "Ask before every non-read action" },
                { "value": "full_auto", "name": "Full Auto", "description": "Auto-run inside workspace; ask on destructive ops" },
                { "value": "full_access", "name": "Full Access", "description": "Unrestricted paths and shell execution" }
            ]
        }),
        json!({
            "id": "plan_model",
            "name": "Dual Plan Model",
            "category": "secondary_model",
            "currentValue": effective_plan,
            "options": secondary_model_opts.clone()
        }),
        json!({
            "id": "subagent_model",
            "name": "Subagent Model",
            "category": "secondary_model",
            "currentValue": effective_sub,
            "options": secondary_model_opts
        }),
    ]
}

fn native_slash_commands() -> Vec<Value> {
    vec![
        json!({ "name": "goal", "description": "Run autonomous goal loop (/goal <task> [--check \"cmd\"] [--turns 10])" }),
        json!({ "name": "plan", "description": "Switch to read-only Plan mode (uses Dual Plan Model if set)" }),
        json!({ "name": "code", "description": "Switch to full Code execution mode" }),
        json!({ "name": "chat", "description": "Switch to lightweight Chat mode (no repo/shell tools)" }),
        json!({ "name": "caveman", "description": "Token-saving concise style (/caveman off|lite|full|ultra)" }),
        json!({ "name": "btw", "description": "Ask a quick side question without polluting main context" }),
        json!({ "name": "cost", "description": "Show session and lifetime token usage, cache hits, and tok/s" }),
        json!({ "name": "compact", "description": "Summarize older turns into compact session memory" }),
        json!({ "name": "autocompact", "description": "Set per-chat auto-compaction threshold (e.g. 120k or default)" }),
        json!({ "name": "checkpoints", "description": "List durable file checkpoints in this chat" }),
        json!({ "name": "rewind", "description": "Restore a file checkpoint (/rewind last or /rewind <id>)" }),
        json!({ "name": "map", "description": "Show multi-language Repo Map of workspace symbols" }),
        json!({ "name": "mcp", "description": "Inspect connected native MCP servers/tools (/mcp reload)" }),
        json!({ "name": "skills", "description": "List discovered Markdown skills available to load on demand" }),
        json!({ "name": "schedule", "description": "List autonomous scheduled automations running in sevensinsd" }),
        json!({ "name": "debug", "description": "Show recent LLM request telemetry and Android device bridge status" }),
        json!({ "name": "init", "description": "Generate starter AGENTS.md from workspace structure" }),
        json!({ "name": "doctor", "description": "Run native engine, provider, and Linux tool diagnostics" }),
        json!({ "name": "clear", "description": "Reset conversation context in this session" }),
    ]
}

fn parse_token_shorthand(raw: &str) -> Option<u64> {
    let clean = raw.trim().to_ascii_lowercase();
    if let Some(num) = clean.strip_suffix('k') {
        num.trim().parse::<u64>().ok().map(|n| n.saturating_mul(1_000))
    } else if let Some(num) = clean.strip_suffix('m') {
        num.trim().parse::<u64>().ok().map(|n| n.saturating_mul(1_000_000))
    } else {
        clean.parse::<u64>().ok()
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::engine::tools::{execute_tool, ToolContext};
    use std::collections::HashMap;
    use std::sync::Mutex as StdMutex;

    #[tokio::test]
    async fn native_engine_slash_commands_and_tool_checkpoints_work_end_to_end() {
        let dir = std::env::temp_dir().join(format!("sevensins-eng-{}", uuid::Uuid::new_v4()));
        let paths = DaemonPaths::for_test(&dir);
        paths.ensure_dirs().unwrap();
        let ws = paths.default_workspace();
        let (events, _) = broadcast::channel(32);
        #[allow(deprecated)]
        let _ = rustls::crypto::ring::default_provider().install_default();
        let engine = NativeEngine::new(paths.clone(), Client::new(), events).unwrap();

        let sid = engine
            .new_session(Some(ws.to_string_lossy().to_string()))
            .await
            .unwrap();
        assert_eq!(engine.active_session_id().await.as_deref(), Some(sid.as_str()));

        // Slash commands: /plan -> /code -> /autocompact -> /doctor
        engine.send_prompt("/plan".into(), Vec::new()).await.unwrap();
        assert_eq!(engine.db.get_session(&sid).unwrap().unwrap().mode, "plan");

        engine.send_prompt("/code".into(), Vec::new()).await.unwrap();
        assert_eq!(engine.db.get_session(&sid).unwrap().unwrap().mode, "code");

        engine
            .send_prompt("/autocompact 96k".into(), Vec::new())
            .await
            .unwrap();
        assert_eq!(
            engine.db.get_session(&sid).unwrap().unwrap().auto_compact_tokens,
            Some(96_000)
        );

        engine.send_prompt("/doctor".into(), Vec::new()).await.unwrap();
        let snap = engine.build_snapshot().await;
        assert!(snap.ready);
        assert!(snap.ready);
        let doctor = &snap.messages.last().unwrap().tools[0];
        assert_eq!(doctor.kind, "report");
        assert!(doctor.raw_output.contains("Sevensins Native Engine Doctor"));

        // Direct tool execution + durable checkpoint + /rewind last + secret redaction
        let (_cancel_tx, cancel_rx) = watch::channel(false);
        let ctx = ToolContext {
            session_id: sid.clone(),
            message_id: "a-test".into(),
            tool_call_id: "tc-write".into(),
            cwd: ws.clone(),
            db: Arc::clone(&engine.db),
            paths: paths.clone(),
            secrets: vec!["sk-super-secret-token-999".into()],
            full_access: false,
            cancel_rx: cancel_rx.clone(),
            tool_outputs: Arc::new(StdMutex::new(HashMap::new())),
            verifications: Arc::new(StdMutex::new(Vec::new())),
        };

        let wres = execute_tool(
            "write_file",
            &json!({ "path": "hello.txt", "content": "alpha\nbeta\ngamma\n" }),
            &ctx,
        )
        .await;
        assert!(wres.ok, "write_file failed: {}", wres.output);

        let eres = execute_tool(
            "edit_file",
            &json!({ "path": "hello.txt", "old_text": "beta", "new_text": "BETA_UPDATED" }),
            &ctx,
        )
        .await;
        assert!(eres.ok, "edit_file failed: {}", eres.output);
        assert_eq!(
            std::fs::read_to_string(ws.join("hello.txt")).unwrap(),
            "alpha\nBETA_UPDATED\ngamma\n"
        );

        // /rewind last should restore hello.txt back to "alpha\nbeta\ngamma\n"
        engine
            .send_prompt("/rewind last".into(), Vec::new())
            .await
            .unwrap();
        assert_eq!(
            std::fs::read_to_string(ws.join("hello.txt")).unwrap(),
            "alpha\nbeta\ngamma\n"
        );

        // Shell execution + secret redaction
        let sres = execute_tool(
            "shell_exec",
            &json!({ "command": "echo key=sk-super-secret-token-999" }),
            &ctx,
        )
        .await;
        assert!(sres.ok);
        assert!(sres.output.contains("[REDACTED_SECRET]"));
        assert!(!sres.output.contains("sk-super-secret-token-999"));

        let _ = std::fs::remove_dir_all(dir);
    }

    #[tokio::test]
    async fn dual_planning_context_editing_cost_and_goal_shell_check_work() {
        let dir = std::env::temp_dir().join(format!("sevensins-p2-{}", uuid::Uuid::new_v4()));
        let paths = DaemonPaths::for_test(&dir);
        paths.ensure_dirs().unwrap();
        let ws = paths.default_workspace();
        let (events, _) = broadcast::channel(32);
        #[allow(deprecated)]
        let _ = rustls::crypto::ring::default_provider().install_default();
        let engine = NativeEngine::new(paths.clone(), Client::new(), events).unwrap();

        let sid = engine
            .new_session(Some(ws.to_string_lossy().to_string()))
            .await
            .unwrap();

        // Dual planning + subagent model pinning
        engine
            .set_config_option("plan_model", "anthropic/claude-opus")
            .await
            .unwrap();
        engine
            .set_config_option("subagent_model", "openai/gpt-5-mini")
            .await
            .unwrap();
        let rec = engine.db.get_session(&sid).unwrap().unwrap();
        assert_eq!(rec.plan_model_ref, "anthropic/claude-opus");
        assert_eq!(rec.subagent_model_ref, "openai/gpt-5-mini");

        // Context editing roundtrip
        engine
            .update_session_context(
                Some(&sid),
                Some("Summary of earlier work".into()),
                Some("Always run cargo test".into()),
                Some(Some(90_000)),
            )
            .await
            .unwrap();
        let ctx_val = engine.get_session_context(Some(&sid)).await.unwrap();
        assert_eq!(ctx_val["summary"], "Summary of earlier work");
        assert_eq!(ctx_val["pinned_instructions"], "Always run cargo test");
        assert_eq!(ctx_val["auto_compact_tokens"], 90_000);

        // /cost command & usage telemetry
        engine
            .db
            .record_usage(&crate::engine::db::UsageEntry {
                session_id: sid.clone(),
                provider_id: "p1".into(),
                model_id: "m1".into(),
                input_tokens: 1000,
                output_tokens: 250,
                cache_read_tokens: 400,
                duration_ms: 2500,
                first_token_ms: 300,
                status: "ok".into(),
                created_at: 100,
            })
            .unwrap();
        engine.send_prompt("/cost".into(), Vec::new()).await.unwrap();
        let snap = engine.build_snapshot().await;
        let cost_reply = &snap.messages.last().unwrap().tools[0].raw_output;
        assert!(cost_reply.contains("1000 in / 250 out"));
        assert!(cost_reply.contains("40.0%"));

        // Independent goal shell verifier (pass & fail)
        let (_tx, rx) = watch::channel(false);
        let (ok, out) = run_goal_shell_check(&ws, "echo verified_ok", rx.clone())
            .await
            .unwrap();
        assert!(ok);
        assert!(out.contains("verified_ok"));
        let (ok2, _) = run_goal_shell_check(&ws, "exit 2", rx).await.unwrap();
        assert!(!ok2);

        let _ = std::fs::remove_dir_all(dir);
    }

    #[tokio::test]
    async fn send_prompt_and_config_do_not_deadlock_when_no_active_session() {
        #[allow(deprecated)]
        let _ = rustls::crypto::ring::default_provider().install_default();
        let dir = std::env::temp_dir().join(format!("sevensins_deadlock_{}", uuid::Uuid::new_v4()));
        let ws = dir.join("ws");
        std::fs::create_dir_all(&ws).unwrap();
        let paths = DaemonPaths {
            data_dir: dir.join("data"),
            home_dir: dir.clone(),
            bin_dir: dir.join("bin"),
            token_file: dir.join("data").join("token"),
        };
        paths.ensure_dirs().unwrap();
        let (tx, _) = broadcast::channel(32);
        let engine = NativeEngine::new(paths, Client::new(), tx).unwrap();

        // With active_session_id == None, send_prompt and set_config_option must NOT deadlock
        tokio::time::timeout(
            Duration::from_secs(3),
            engine.send_prompt("/doctor".into(), Vec::new()),
        )
        .await
        .expect("send_prompt deadlocked when active_session_id was None")
        .unwrap();

        // Delete active session -> active_session_id becomes None again, then test set_config_option
        let sid = engine.active_session_id().await.unwrap();
        engine.delete_session(&sid).await.unwrap();
        assert!(engine.active_session_id().await.is_none());

        tokio::time::timeout(
            Duration::from_secs(3),
            engine.set_config_option("mode", "chat"),
        )
        .await
        .expect("set_config_option deadlocked when active_session_id was None")
        .unwrap();

        let _ = std::fs::remove_dir_all(dir);
    }
}
