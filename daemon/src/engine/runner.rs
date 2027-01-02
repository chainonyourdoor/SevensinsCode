//! Core Sevensins Native Agent execution loop:
//! system prompt assembly, context hygiene & compaction, streaming LLM turns,
//! mid-run steering, permission gating, parallel read-only tool batching,
//! verification tracking, and durable SQLite persistence.

use crate::types::{
    AttachmentRef, ChatMessage, PendingPermission, PermissionOption, ToolCallState,
};
use crate::config::DaemonPaths;
use crate::engine::db::{EngineDb, NativeSessionRecord, UsageEntry};
use crate::engine::history::{
    after_mark, build_llm_messages, shrink_stale_tool_results, Transcript,
};
use crate::engine::hooks::{
    list_available_skills, run_post_tool_hooks, run_pre_tool_hooks, run_stop_hooks,
    PreHookDecision, StopHookDecision,
};
use crate::engine::llm::router::stream_with_resilience;
use crate::engine::llm::{
    estimate_context_window, estimate_tokens_str, LlmContentPart, LlmError, LlmMessage, LlmRequest,
    StreamEvent, ThinkingLevel,
};
use crate::engine::summarize::{compaction_card, Summarizer};
use crate::engine::subagent::{run_subagent_tool, subagent_tool_def, SubagentParentCtx};
use crate::engine::tools::codegraph::build_repo_map;
use crate::engine::tools::device_rpc::DeviceBridge;
use crate::engine::tools::mcp::McpHub;
use crate::engine::tools::{
    all_tool_defs, execute_tool, is_read_only_tool, tool_display_title, tool_risk, ToolContext,
    ToolExecResult, ToolRisk, VerificationRecord,
};
use crate::providers::{collect_all_secret_keys, load_effective_providers};
use crate::workspace::load_memories;
use base64::Engine;
use futures_util::future::join_all;
use reqwest::Client;
use serde_json::{json, Value};
use std::collections::hash_map::DefaultHasher;
use std::collections::{BTreeMap, HashMap};
use std::fs;
use std::hash::{Hash, Hasher};
use std::path::{Path, PathBuf};
use std::sync::{Arc, Mutex as StdMutex};
use std::time::Duration;
use tokio::sync::{broadcast, mpsc, oneshot, watch, Mutex};

const MAX_AGENT_ITERATIONS: usize = 40;
const STALL_TIMEOUT_SECS: u64 = 180;

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum PermissionMode {
    ConfirmAll,
    ConfirmRisky,
    FullAuto,
    FullAccess,
}

impl PermissionMode {
    pub fn from_str(raw: &str) -> Self {
        match raw.trim().to_ascii_lowercase().as_str() {
            "confirm_all" | "strict" => Self::ConfirmAll,
            "full_auto" | "auto" => Self::FullAuto,
            "full_access" | "unrestricted" => Self::FullAccess,
            _ => Self::ConfirmRisky,
        }
    }
}

pub struct SessionRun {
    pub cancel_tx: watch::Sender<bool>,
    pub steering_tx: mpsc::UnboundedSender<(String, Vec<AttachmentRef>)>,
    pub pending_permissions: Mutex<BTreeMap<String, PendingPermission>>,
    pub permission_waiters: Mutex<HashMap<String, oneshot::Sender<String>>>,
    pub live_messages: Mutex<Vec<ChatMessage>>,
    pub tool_outputs: Arc<StdMutex<HashMap<String, String>>>,
    pub verifications: Arc<StdMutex<Vec<VerificationRecord>>>,
    pub subagent_action_lock: Arc<Mutex<()>>,
}

impl SessionRun {
    pub fn new(_session_id: String, initial_messages: Vec<ChatMessage>) -> (Arc<Self>, watch::Receiver<bool>, mpsc::UnboundedReceiver<(String, Vec<AttachmentRef>)>) {
        let (cancel_tx, cancel_rx) = watch::channel(false);
        let (steering_tx, steering_rx) = mpsc::unbounded_channel();
        let run = Arc::new(Self {
            cancel_tx,
            steering_tx,
            pending_permissions: Mutex::new(BTreeMap::new()),
            permission_waiters: Mutex::new(HashMap::new()),
            live_messages: Mutex::new(initial_messages),
            tool_outputs: Arc::new(StdMutex::new(HashMap::new())),
            verifications: Arc::new(StdMutex::new(Vec::new())),
            subagent_action_lock: Arc::new(Mutex::new(())),
        });
        (run, cancel_rx, steering_rx)
    }

    pub fn cancel(&self) {
        let _ = self.cancel_tx.send(true);
    }

    pub async fn resolve_permission(&self, rpc_id: &str, option_id: &str) -> Result<(), String> {
        self.pending_permissions.lock().await.remove(rpc_id);
        let tx = self.permission_waiters.lock().await.remove(rpc_id);
        if let Some(waiter) = tx {
            let _ = waiter.send(option_id.to_string());
            Ok(())
        } else {
            Err("Permission request not found".to_string())
        }
    }
}

pub struct RunParams {
    pub paths: DaemonPaths,
    pub db: Arc<EngineDb>,
    pub mcp: Arc<McpHub>,
    pub device_bridge: Arc<DeviceBridge>,
    pub infinite_acp: Arc<crate::acp_client::AcpClient>,
    pub agy_acp: Arc<crate::acp_client::AcpClient>,
    pub http: Client,
    pub events: broadcast::Sender<Value>,
    pub active_session_id: Arc<Mutex<Option<String>>>,
    pub auto_approve: Arc<StdMutex<bool>>,
    pub session: NativeSessionRecord,
    pub run: Arc<SessionRun>,
    pub cancel_rx: watch::Receiver<bool>,
    pub steering_rx: mpsc::UnboundedReceiver<(String, Vec<AttachmentRef>)>,
}

pub async fn run_agent_turn(mut params: RunParams) -> Result<NativeSessionRecord, String> {
    let sid = params.session.id.clone();
    let mut session = params.session.clone();
    let is_plan_mode = session.mode == "plan";
    let is_chat_mode = session.mode == "chat";
    let perm_mode = PermissionMode::from_str(&session.permission_mode);
    let thinking = ThinkingLevel::from_str(&session.thought_level);
    let cwd_path = PathBuf::from(&session.cwd);
    let effective_model_ref = if is_plan_mode && !session.plan_model_ref.trim().is_empty() {
        session.plan_model_ref.clone()
    } else {
        session.model_ref.clone()
    };

    // Build LLM conversation history from persisted messages
    let initial_ui_msgs = params.run.live_messages.lock().await.clone();
    let transcripts = params.db.load_transcripts(&sid).unwrap_or_default();
    // Keep earlier outputs reachable through `read_tool_output`.
    if let Ok(mut outputs) = params.run.tool_outputs.lock() {
        for msg in transcripts.values().flatten() {
            if let LlmMessage::ToolResult { tool_call_id, content, .. } = msg {
                outputs.insert(tool_call_id.clone(), content.clone());
            }
        }
    }
    // Chat mode sends no tool definitions, so it replays text notes only.
    let replay = if is_chat_mode { HashMap::new() } else { transcripts };
    let mark = params.db.load_compaction_mark(&sid).unwrap_or_default();
    let mut llm_history = Transcript::new(build_llm_messages(
        after_mark(&initial_ui_msgs, mark.as_deref()),
        &replay,
    ));
    let latest_user_text = initial_ui_msgs
        .iter()
        .rev()
        .find(|m| m.role == "USER")
        .map(|m| m.text.clone())
        .unwrap_or_default();

    // Create the live assistant message for this turn
    let assistant_seq = initial_ui_msgs.len() as i64;
    let assistant_id = format!("a-{}", uuid::Uuid::new_v4());
    let assistant_msg = ChatMessage {
        id: assistant_id.clone(),
        role: "ASSISTANT".to_string(),
        text: String::new(),
        thought: String::new(),
        attachments: Vec::new(),
        tools: Vec::new(),
        plan: Vec::new(),
        streaming: true,
        timestamp: chrono::Utc::now().timestamp_millis(),
        error: None,
    };
    {
        let mut live = params.run.live_messages.lock().await;
        live.push(assistant_msg.clone());
    }
    let _ = params.db.upsert_message(&sid, assistant_seq, &assistant_msg);

    // Route Agy Account models through persistent `agy acp` (with shared profile, memory,
    // cross-model handoff, multimodal attachments, interactive permissions & undo checkpoints!)
    if effective_model_ref.starts_with(&format!("{}/", crate::agy::AGY_PROVIDER_ID)) {
        let latest_attachments: Vec<AttachmentRef> = initial_ui_msgs
            .iter()
            .rev()
            .find(|m| m.role == "USER")
            .map(|m| m.attachments.clone())
            .unwrap_or_default();

        let external = crate::agy::load_mapped_agy_session(&params.paths, &sid);
        let last_synced = external.as_ref().map(|m| m.last_synced_msg_count).unwrap_or(0);
        let ext_prompt_bundle = build_external_prompt_bundle(
            &params.paths,
            &params.db,
            &session,
            &cwd_path,
            &initial_ui_msgs,
            last_synced,
            &latest_user_text,
        );
        let context_synced = match external.as_ref().map(|m| m.external_id.as_str()) {
            Some(ext_id) if !ext_id.is_empty() => {
                params
                    .agy_acp
                    .context_already_sent(ext_id, ext_prompt_bundle.context_hash)
                    .await
            }
            _ => false,
        };
        let acp_prompt = if context_synced {
            &ext_prompt_bundle.compact_prompt
        } else {
            &ext_prompt_bundle.full_prompt
        };
        let cwd_snap = cwd_path.clone();
        // Must finish before the agent runs, or undo records already-edited files.
        let before_snap = tokio::task::spawn_blocking(move || snapshot_workspace_files(&cwd_snap))
            .await
            .unwrap_or_default();

        let events_c = params.events.clone();
        let active_sid_c = Arc::clone(&params.active_session_id);
        let sid_c = sid.clone();
        let run_c = Arc::clone(&params.run);
        let aid_c = assistant_id.clone();
        let agy_acp_c = Arc::clone(&params.agy_acp);

        if active_sid_c.lock().await.as_deref() == Some(sid.as_str()) {
            let clean_agy = effective_model_ref
                .strip_prefix(&format!("{}/", crate::agy::AGY_PROVIDER_ID))
                .unwrap_or(&effective_model_ref);
            let _ = events_c.send(json!({
                "type": "update",
                "update": {
                    "sessionUpdate": "status",
                    "phase": format!("Connecting to {clean_agy}…"),
                    "detail": "Agy ACP runtime",
                    "tone": "working"
                }
            }));
        }

        let (acp_tx, mut acp_rx) = mpsc::unbounded_channel::<crate::acp_client::AcpEvent>();
        let forwarder = tokio::spawn(async move {
            while let Some(ev) = acp_rx.recv().await {
                let is_viewed = active_sid_c.lock().await.as_deref() == Some(sid_c.as_str());
                match ev {
                    crate::acp_client::AcpEvent::Thought(t) => {
                        {
                            let mut live = run_c.live_messages.lock().await;
                            if let Some(m) = live.iter_mut().find(|m| m.id == aid_c) {
                                m.thought.push_str(&t);
                            }
                        }
                        if is_viewed {
                            let _ = events_c.send(json!({
                                "type": "update",
                                "update": {
                                    "sessionUpdate": "agent_thought_chunk",
                                    "content": { "type": "text", "text": t }
                                }
                            }));
                        }
                    }
                    crate::acp_client::AcpEvent::Text(t) => {
                        {
                            let mut live = run_c.live_messages.lock().await;
                            if let Some(m) = live.iter_mut().find(|m| m.id == aid_c) {
                                m.text.push_str(&t);
                            }
                        }
                        if is_viewed {
                            let _ = events_c.send(json!({
                                "type": "update",
                                "update": {
                                    "sessionUpdate": "agent_message_chunk",
                                    "content": { "type": "text", "text": t }
                                }
                            }));
                        }
                    }
                    crate::acp_client::AcpEvent::Tool {
                        id,
                        name,
                        title,
                        status,
                        kind,
                        raw_input,
                        raw_output,
                    } => {
                        let tc = ToolCallState {
                            tool_call_id: id.clone(),
                            name: name.clone(),
                            title: title.clone(),
                            status: status.clone(),
                            kind: kind.clone(),
                            raw_input: raw_input.clone(),
                            raw_output: raw_output.clone(),
                        };
                        {
                            let mut live = run_c.live_messages.lock().await;
                            if let Some(m) = live.iter_mut().find(|m| m.id == aid_c) {
                                if let Some(slot) = m.tools.iter_mut().find(|x| x.tool_call_id == id) {
                                    *slot = tc;
                                } else {
                                    m.tools.push(tc);
                                }
                            }
                        }
                        if is_viewed {
                            let _ = events_c.send(json!({
                                "type": "update",
                                "update": {
                                    "sessionUpdate": "tool_call_update",
                                    "toolCallId": id,
                                    "name": name,
                                    "title": title,
                                    "status": status,
                                    "kind": kind,
                                    "rawInput": raw_input,
                                    "rawOutput": raw_output
                                }
                            }));
                        }
                    }
                    crate::acp_client::AcpEvent::Plan(entries) => {
                        {
                            let mut live = run_c.live_messages.lock().await;
                            if let Some(m) = live.iter_mut().find(|m| m.id == aid_c) {
                                m.plan = entries.clone();
                            }
                        }
                        if is_viewed {
                            let _ = events_c.send(json!({
                                "type": "update",
                                "update": {
                                    "sessionUpdate": "plan",
                                    "entries": entries
                                }
                            }));
                        }
                    }
                    crate::acp_client::AcpEvent::Usage { used, size } => {
                        if is_viewed && size > 0 {
                            let _ = events_c.send(json!({
                                "type": "update",
                                "update": {
                                    "sessionUpdate": "usage_update",
                                    "used": used,
                                    "size": size
                                }
                            }));
                        }
                    }
                    crate::acp_client::AcpEvent::PermissionRequest {
                        rpc_id,
                        rpc_id_str,
                        title,
                        name,
                        detail,
                        options,
                    } => {
                        let perm = PendingPermission {
                            rpc_id: rpc_id.clone(),
                            rpc_id_str: rpc_id_str.clone(),
                            session_id: sid_c.clone(),
                            tool_title: title,
                            tool_name: name,
                            tool_detail: detail,
                            options,
                            created_at: chrono::Utc::now().timestamp_millis(),
                        };
                        let (tx, rx) = oneshot::channel::<String>();
                        run_c
                            .pending_permissions
                            .lock()
                            .await
                            .insert(rpc_id_str.clone(), perm.clone());
                        run_c
                            .permission_waiters
                            .lock()
                            .await
                            .insert(rpc_id_str.clone(), tx);
                        if is_viewed {
                            let _ = events_c.send(json!({
                                "type": "permission_request",
                                "permission": perm
                            }));
                        }
                        let agy_acp_reply = Arc::clone(&agy_acp_c);
                        let offered = perm.options.clone();
                        let ev_reply = events_c.clone();
                        let rid_reply = rpc_id_str.clone();
                        tokio::spawn(async move {
                            let chosen = rx.await.unwrap_or_else(|_| "reject".to_string());
                            let chosen = crate::acp_client::once_only(&offered, chosen);
                            let _ = agy_acp_reply.respond_permission(rpc_id, &chosen).await;
                            let _ = ev_reply.send(json!({
                                "type": "permission_resolved",
                                "rpc_id": rid_reply
                            }));
                        });
                    }
                }
            }
        });

        let acp_res = match crate::agy::find_agy_binary(&params.paths) {
            None => Err("Antigravity CLI (agy) is not installed in this container".to_string()),
            Some(binary) => {
                let spec = crate::acp_client::AcpLaunchSpec {
                    label: "Agy".to_string(),
                    binary,
                    args: vec!["acp".to_string()],
                    env: crate::agy::agy_cmd_env(&params.paths.home_dir),
                };
                let config = crate::acp_client::AcpTurnConfig {
                    model_id: Some(crate::agy::resolve_agy_raw_model_id(
                        &params.paths,
                        &effective_model_ref,
                        thinking.as_str(),
                    )),
                    mode_id: is_plan_mode.then(|| "plan".to_string()),
                    thought_level: None,
                };
                let ctx_hash = ext_prompt_bundle.context_hash;
                let agy_acp_mark = Arc::clone(&params.agy_acp);
                let run_out = params
                    .agy_acp
                    .run_turn(
                        &spec,
                        &sid,
                        external.as_ref().map(|m| m.external_id.as_str()),
                        &cwd_path,
                        &config,
                        acp_prompt,
                        &latest_attachments,
                        Arc::clone(&params.db),
                        perm_mode,
                        Arc::clone(&params.auto_approve),
                        params.cancel_rx.clone(),
                        acp_tx,
                    )
                    .await;
                match run_out {
                    Ok(out) => {
                        agy_acp_mark
                            .mark_context_sent(&out.external_session_id, ctx_hash)
                            .await;
                        crate::agy::save_mapped_agy_session(
                            &params.paths,
                            &sid,
                            &out.external_session_id,
                            last_synced,
                        );
                        Ok(crate::agy::AgyTurnOutcome {
                            text: out.text,
                            thought: out.thought,
                            input_tokens: out.input_tokens,
                            output_tokens: out.output_tokens,
                            cache_read_tokens: out.cache_read_tokens,
                            duration_ms: out.duration_ms,
                            first_token_ms: out.first_token_ms,
                        })
                    }
                    Err(e) => Err(e),
                }
            }
        };
        let _ = forwarder.await;

        // Clean up any dangling ACP permission prompts on turn exit/cancel
        {
            params.run.pending_permissions.lock().await.clear();
            params.run.permission_waiters.lock().await.clear();
        }

        // Transparent fallback to headless stream-json ONLY if persistent ACP failed before streaming
        let agy_res = match acp_res {
            Ok(out) => Ok(out),
            Err(acp_err) if !acp_err.eq_ignore_ascii_case("Cancelled") => {
                let already_streamed = {
                    let live = params.run.live_messages.lock().await;
                    live.iter()
                        .find(|m| m.id == assistant_id)
                        .is_some_and(|m| !m.text.is_empty() || !m.tools.is_empty())
                };
                if already_streamed {
                    Err(acp_err)
                } else {
                    let is_viewed = params.active_session_id.lock().await.as_deref() == Some(sid.as_str());
                    let events_fb = params.events.clone();
                    let run_fb = Arc::clone(&params.run);
                    let aid_fb = assistant_id.clone();
                    let (chunk_tx, mut chunk_rx) = mpsc::unbounded_channel::<crate::agy::AgyStreamChunk>();
                    let fb_fwd = tokio::spawn(async move {
                        while let Some(ch) = chunk_rx.recv().await {
                            match ch {
                                crate::agy::AgyStreamChunk::Thought(t) => {
                                    {
                                        let mut live = run_fb.live_messages.lock().await;
                                        if let Some(m) = live.iter_mut().find(|m| m.id == aid_fb) {
                                            m.thought.push_str(&t);
                                        }
                                    }
                                    if is_viewed {
                                        let _ = events_fb.send(json!({
                                            "type": "update",
                                            "update": { "sessionUpdate": "agent_thought_chunk", "content": { "type": "text", "text": t } }
                                        }));
                                    }
                                }
                                crate::agy::AgyStreamChunk::Text(t) => {
                                    {
                                        let mut live = run_fb.live_messages.lock().await;
                                        if let Some(m) = live.iter_mut().find(|m| m.id == aid_fb) {
                                            m.text.push_str(&t);
                                        }
                                    }
                                    if is_viewed {
                                        let _ = events_fb.send(json!({
                                            "type": "update",
                                            "update": { "sessionUpdate": "agent_message_chunk", "content": { "type": "text", "text": t } }
                                        }));
                                    }
                                }
                                crate::agy::AgyStreamChunk::Tool { id, name, title, status, raw_input, raw_output } => {
                                    let tc = ToolCallState {
                                        tool_call_id: id.clone(), name: name.clone(), title: title.clone(),
                                        status: status.clone(), kind: "tool".to_string(),
                                        raw_input: raw_input.clone(), raw_output: raw_output.clone(),
                                    };
                                    {
                                        let mut live = run_fb.live_messages.lock().await;
                                        if let Some(m) = live.iter_mut().find(|m| m.id == aid_fb) {
                                            if let Some(slot) = m.tools.iter_mut().find(|x| x.tool_call_id == id) {
                                                *slot = tc;
                                            } else {
                                                m.tools.push(tc);
                                            }
                                        }
                                    }
                                    if is_viewed {
                                        let _ = events_fb.send(json!({
                                            "type": "update",
                                            "update": {
                                                "sessionUpdate": "tool_call_update",
                                                "toolCallId": id, "name": name, "title": title,
                                                "status": status, "kind": "tool",
                                                "rawInput": raw_input, "rawOutput": raw_output
                                            }
                                        }));
                                    }
                                }
                            }
                        }
                    });
                    let live_perm = params
                        .db
                        .get_session(&sid)
                        .ok()
                        .flatten()
                        .map_or(perm_mode, |s| PermissionMode::from_str(&s.permission_mode));
                    let fb_res = crate::agy::run_agy_turn(
                        &params.paths,
                        &sid,
                        &cwd_path,
                        &effective_model_ref,
                        thinking.as_str(),
                        &session.mode,
                        &ext_prompt_bundle.full_prompt,
                        live_perm == PermissionMode::FullAccess,
                        params.cancel_rx.clone(),
                        move |ch| {
                            let _ = chunk_tx.send(ch);
                        },
                    )
                    .await;
                    let _ = fb_fwd.await;
                    fb_res
                }
            }
            Err(cancelled) => Err(cancelled),
        };

        let turn_error = match agy_res {
            Ok(out) => {
                session.total_input_tokens = session.total_input_tokens.saturating_add(out.input_tokens);
                session.total_output_tokens = session.total_output_tokens.saturating_add(out.output_tokens);
                session.total_cache_read = session.total_cache_read.saturating_add(out.cache_read_tokens);
                session.context_used = out.input_tokens.saturating_add(out.cache_read_tokens);
                let _ = params.db.record_usage(&UsageEntry {
                    session_id: sid.clone(),
                    provider_id: crate::agy::AGY_PROVIDER_ID.to_string(),
                    model_id: effective_model_ref
                        .strip_prefix(&format!("{}/", crate::agy::AGY_PROVIDER_ID))
                        .unwrap_or(&effective_model_ref)
                        .to_string(),
                    input_tokens: out.input_tokens,
                    output_tokens: out.output_tokens,
                    cache_read_tokens: out.cache_read_tokens,
                    duration_ms: out.duration_ms,
                    first_token_ms: out.first_token_ms,
                    status: "ok".to_string(),
                    created_at: chrono::Utc::now().timestamp_millis(),
                });
                crate::agy::update_mapped_agy_sync_count(
                    &params.paths,
                    &sid,
                    initial_ui_msgs.len() + 1,
                );
                None
            }
            Err(e) => Some(e),
        };

        spawn_external_checkpoints(
            Arc::clone(&params.db),
            sid.clone(),
            assistant_id.clone(),
            cwd_path.clone(),
            before_snap,
        );
        finalize_turn_skill_proposals(
            &params.paths,
            &sid,
            &params.run,
            &assistant_id,
            &params.events,
        )
        .await;

        {
            let mut live = params.run.live_messages.lock().await;
            if let Some(m) = live.iter_mut().find(|m| m.id == assistant_id) {
                m.streaming = false;
                settle_unfinished_tools(m);
                if let Some(ref err) = turn_error {
                    m.error = Some(err.clone());
                }
            }
        }
        persist_live_assistant(&params.db, &sid, assistant_seq, &params.run, &assistant_id).await;
        session.updated_at = chrono::Utc::now().timestamp_millis();
        let _ = params.db.update_session_progress(&session);

        return match turn_error {
            Some(err) => Err(err),
            None => Ok(session),
        };
    }

    // Route OpenCode Infinite free models through persistent `opencode acp`
    // over `infinite-sidecar`'s rotating gate (with live interactive permission cards,
    // mid-turn mode switches, multimodal attachments, plan/tool streaming & undo checkpoints).
    if effective_model_ref.starts_with(&format!("{}/", crate::infinite::INFINITE_PROVIDER_ID)) {
        let latest_attachments: Vec<AttachmentRef> = initial_ui_msgs
            .iter()
            .rev()
            .find(|m| m.role == "USER")
            .map(|m| m.attachments.clone())
            .unwrap_or_default();
        let mapped_inf = crate::infinite::load_mapped_infinite_session(&params.paths, &sid);
        let last_synced = mapped_inf.as_ref().map(|m| m.last_synced_msg_count).unwrap_or(0);
        let ext_prompt_bundle = build_external_prompt_bundle(
            &params.paths,
            &params.db,
            &session,
            &cwd_path,
            &initial_ui_msgs,
            last_synced,
            &latest_user_text,
        );
        let context_synced = match mapped_inf.as_ref().map(|m| m.external_id.as_str()) {
            Some(ext_id) if !ext_id.is_empty() => {
                params
                    .infinite_acp
                    .context_already_sent(ext_id, ext_prompt_bundle.context_hash)
                    .await
            }
            _ => false,
        };
        let inf_prompt = if context_synced {
            &ext_prompt_bundle.compact_prompt
        } else {
            &ext_prompt_bundle.full_prompt
        };
        let cwd_snap = cwd_path.clone();
        // Must finish before the agent runs, or undo records already-edited files.
        let before_snap = tokio::task::spawn_blocking(move || snapshot_workspace_files(&cwd_snap))
            .await
            .unwrap_or_default();
        let is_viewed = params.active_session_id.lock().await.as_deref() == Some(sid.as_str());
        let events_c = params.events.clone();
        let active_sid_c = Arc::clone(&params.active_session_id);
        let sid_c = sid.clone();
        let run_c = Arc::clone(&params.run);
        let aid_c = assistant_id.clone();
        let acp_c = Arc::clone(&params.infinite_acp);
        let cancel_c = params.cancel_rx.clone();

        let (inf_tx, mut inf_rx) = mpsc::unbounded_channel::<crate::infinite::InfiniteEvent>();
        let forwarder = tokio::spawn(async move {
            while let Some(ev) = inf_rx.recv().await {
                let viewed_now =
                    active_sid_c.lock().await.as_deref() == Some(sid_c.as_str()) || is_viewed;
                match ev {
                    crate::infinite::InfiniteEvent::Status {
                        phase,
                        detail,
                        step,
                        total,
                    } => {
                        if viewed_now {
                            let _ = events_c.send(json!({
                                "type": "update",
                                "update": {
                                    "sessionUpdate": "status",
                                    "phase": phase,
                                    "detail": detail,
                                    "tone": "network",
                                    "step": step,
                                    "total": total
                                }
                            }));
                        }
                    }
                    crate::infinite::InfiniteEvent::Acp(crate::acp_client::AcpEvent::Thought(t)) => {
                        {
                            let mut live = run_c.live_messages.lock().await;
                            if let Some(m) = live.iter_mut().find(|m| m.id == aid_c) {
                                m.thought.push_str(&t);
                            }
                        }
                        if viewed_now {
                            let _ = events_c.send(json!({
                                "type": "update",
                                "update": {
                                    "sessionUpdate": "agent_thought_chunk",
                                    "content": { "type": "text", "text": t }
                                }
                            }));
                        }
                    }
                    crate::infinite::InfiniteEvent::Acp(crate::acp_client::AcpEvent::Text(t)) => {
                        {
                            let mut live = run_c.live_messages.lock().await;
                            if let Some(m) = live.iter_mut().find(|m| m.id == aid_c) {
                                m.text.push_str(&t);
                            }
                        }
                        if viewed_now {
                            let _ = events_c.send(json!({
                                "type": "update",
                                "update": {
                                    "sessionUpdate": "agent_message_chunk",
                                    "content": { "type": "text", "text": t }
                                }
                            }));
                        }
                    }
                    crate::infinite::InfiniteEvent::Acp(crate::acp_client::AcpEvent::Tool {
                        id,
                        name,
                        title,
                        status,
                        kind,
                        raw_input,
                        raw_output,
                    }) => {
                        let tc = ToolCallState {
                            tool_call_id: id.clone(),
                            name: name.clone(),
                            title: title.clone(),
                            status: status.clone(),
                            kind: kind.clone(),
                            raw_input: raw_input.clone(),
                            raw_output: raw_output.clone(),
                        };
                        {
                            let mut live = run_c.live_messages.lock().await;
                            if let Some(m) = live.iter_mut().find(|m| m.id == aid_c) {
                                if let Some(slot) = m.tools.iter_mut().find(|x| x.tool_call_id == id)
                                {
                                    *slot = tc;
                                } else {
                                    m.tools.push(tc);
                                }
                            }
                        }
                        if viewed_now {
                            let _ = events_c.send(json!({
                                "type": "update",
                                "update": {
                                    "sessionUpdate": "tool_call_update",
                                    "toolCallId": id,
                                    "name": name,
                                    "title": title,
                                    "status": status,
                                    "kind": kind,
                                    "rawInput": raw_input,
                                    "rawOutput": raw_output
                                }
                            }));
                        }
                    }
                    crate::infinite::InfiniteEvent::Acp(crate::acp_client::AcpEvent::Plan(
                        entries,
                    )) => {
                        {
                            let mut live = run_c.live_messages.lock().await;
                            if let Some(m) = live.iter_mut().find(|m| m.id == aid_c) {
                                m.plan = entries.clone();
                            }
                        }
                        if viewed_now {
                            let _ = events_c.send(json!({
                                "type": "update",
                                "update": {
                                    "sessionUpdate": "plan",
                                    "entries": entries
                                }
                            }));
                        }
                    }
                    crate::infinite::InfiniteEvent::Acp(crate::acp_client::AcpEvent::Usage {
                        used,
                        size,
                    }) => {
                        if viewed_now {
                            let _ = events_c.send(json!({
                                "type": "update",
                                "update": {
                                    "sessionUpdate": "usage_update",
                                    "used": used,
                                    "size": size
                                }
                            }));
                        }
                    }
                    crate::infinite::InfiniteEvent::Acp(
                        crate::acp_client::AcpEvent::PermissionRequest {
                            rpc_id,
                            rpc_id_str,
                            title,
                            name,
                            detail,
                            options,
                        },
                    ) => {
                        let perm = PendingPermission {
                            rpc_id: rpc_id.clone(),
                            rpc_id_str: rpc_id_str.clone(),
                            session_id: sid_c.clone(),
                            tool_title: title,
                            tool_name: name,
                            tool_detail: detail,
                            options,
                            created_at: chrono::Utc::now().timestamp_millis(),
                        };
                        let (tx, rx) = oneshot::channel::<String>();
                        {
                            run_c
                                .pending_permissions
                                .lock()
                                .await
                                .insert(rpc_id_str.clone(), perm.clone());
                            run_c
                                .permission_waiters
                                .lock()
                                .await
                                .insert(rpc_id_str.clone(), tx);
                        }
                        let _ = events_c.send(json!({
                            "type": "permission_request",
                            "permission": perm
                        }));
                        let acp_resp = Arc::clone(&acp_c);
                        let offered = perm.options.clone();
                        let run_resp = Arc::clone(&run_c);
                        let events_resp = events_c.clone();
                        let mut cancel_wait = cancel_c.clone();
                        tokio::spawn(async move {
                            tokio::pin!(rx);
                            let chosen = tokio::select! {
                                biased;
                                _ = cancel_wait.changed() => {
                                    if *cancel_wait.borrow() {
                                        "reject".to_string()
                                    } else {
                                        rx.await.unwrap_or_else(|_| "reject".to_string())
                                    }
                                }
                                res = &mut rx => res.unwrap_or_else(|_| "reject".to_string()),
                            };
                            run_resp.pending_permissions.lock().await.remove(&rpc_id_str);
                            run_resp.permission_waiters.lock().await.remove(&rpc_id_str);
                            let _ = events_resp.send(json!({
                                "type": "permission_resolved",
                                "rpc_id": rpc_id_str
                            }));
                            let chosen = crate::acp_client::once_only(&offered, chosen);
                            let _ = acp_resp.respond_permission(rpc_id, &chosen).await;
                        });
                    }
                }
            }
        });

        let inf_res = crate::infinite::run_infinite_turn(
            &params.paths,
            &params.http,
            &params.infinite_acp,
            &sid,
            &cwd_path,
            &effective_model_ref,
            thinking.as_str(),
            &session.mode,
            inf_prompt,
            &latest_attachments,
            Arc::clone(&params.db),
            perm_mode,
            Arc::clone(&params.auto_approve),
            params.cancel_rx.clone(),
            inf_tx,
        )
        .await;
        let _ = forwarder.await;

        let turn_error = match inf_res {
            Ok(out) => {
                if !out.external_session_id.is_empty() {
                    params
                        .infinite_acp
                        .mark_context_sent(&out.external_session_id, ext_prompt_bundle.context_hash)
                        .await;
                }
                session.total_input_tokens = session.total_input_tokens.saturating_add(out.input_tokens);
                session.total_output_tokens = session.total_output_tokens.saturating_add(out.output_tokens);
                session.total_cache_read = session.total_cache_read.saturating_add(out.cache_read_tokens);
                session.context_used = out.input_tokens.saturating_add(out.cache_read_tokens);
                let _ = params.db.record_usage(&UsageEntry {
                    session_id: sid.clone(),
                    provider_id: crate::infinite::INFINITE_PROVIDER_ID.to_string(),
                    model_id: effective_model_ref
                        .strip_prefix(&format!("{}/", crate::infinite::INFINITE_PROVIDER_ID))
                        .unwrap_or(&effective_model_ref)
                        .to_string(),
                    input_tokens: out.input_tokens,
                    output_tokens: out.output_tokens,
                    cache_read_tokens: out.cache_read_tokens,
                    duration_ms: out.duration_ms,
                    first_token_ms: out.first_token_ms,
                    status: "ok".to_string(),
                    created_at: chrono::Utc::now().timestamp_millis(),
                });
                crate::infinite::update_mapped_infinite_sync_count(
                    &params.paths,
                    &sid,
                    initial_ui_msgs.len() + 1,
                );
                None
            }
            Err(e) => Some(e),
        };

        spawn_external_checkpoints(
            Arc::clone(&params.db),
            sid.clone(),
            assistant_id.clone(),
            cwd_path.clone(),
            before_snap,
        );
        finalize_turn_skill_proposals(
            &params.paths,
            &sid,
            &params.run,
            &assistant_id,
            &params.events,
        )
        .await;

        {
            let mut live = params.run.live_messages.lock().await;
            if let Some(m) = live.iter_mut().find(|m| m.id == assistant_id) {
                m.streaming = false;
                settle_unfinished_tools(m);
                if let Some(ref err) = turn_error {
                    m.error = Some(err.clone());
                }
            }
        }
        persist_live_assistant(&params.db, &sid, assistant_seq, &params.run, &assistant_id).await;
        session.updated_at = chrono::Utc::now().timestamp_millis();
        let _ = params.db.update_session_progress(&session);

        return match turn_error {
            Some(err) => Err(err),
            None => Ok(session),
        };
    }

    let mut turn_error: Option<String> = None;
    let mut stop_hook_nudged = false;

    // Lazy-connect configured native MCP servers only in Code mode (Chat & Plan never expose MCP tools)
    if !is_chat_mode && !is_plan_mode {
        let _ = tokio::time::timeout(
            Duration::from_secs(8),
            params.mcp.ensure_loaded(Some(&cwd_path)),
        )
        .await;
    }

    let store = load_effective_providers(&params.paths);
    let secrets = collect_all_secret_keys(&store);

    // Compact older turns durably before they crowd out this one.
    let window = estimate_context_window(&effective_model_ref);
    let limit = session.auto_compact_tokens.unwrap_or_else(|| (window * 80) / 100).max(16_000);
    if estimate_request_tokens("", &llm_history.history, &[]) > limit * 3 / 4 {
        let summarizer = Summarizer {
            http: &params.http,
            store: &store,
            model_ref: &effective_model_ref,
            cancel_rx: params.cancel_rx.clone(),
        };
        let card_id = format!("compact-{assistant_id}");
        show_compaction(&params, &sid, &assistant_id, &card_id, "in_progress", "Compacting context", "").await;
        let outcome = summarizer
            .compact_session(&params.db, &mut session, &initial_ui_msgs, &replay, limit / 4)
            .await;
        let (status, title, summary) = match &outcome {
            Ok(true) => ("completed", "Context compacted", session.summary.as_str()),
            Ok(false) => ("completed", "Nothing to compact yet", ""),
            Err(e) => ("failed", "Compaction failed", e.as_str()),
        };
        show_compaction(&params, &sid, &assistant_id, &card_id, status, title, summary).await;
        match outcome {
            Ok(true) => {
                let mark = params.db.load_compaction_mark(&sid).unwrap_or_default();
                llm_history = Transcript::new(build_llm_messages(
                    after_mark(&initial_ui_msgs, mark.as_deref()),
                    &replay,
                ));
            }
            Ok(false) => {}
            Err(e) => tracing::warn!("Compaction skipped: {e}"),
        }
    }

    // Build tool definitions and system prompt once per turn (not per tool iteration)
    // to eliminate redundant disk scans and preserve LLM KV prompt caching across tool loops.
    let mut tool_defs = if is_chat_mode {
        Vec::new()
    } else {
        all_tool_defs(is_plan_mode)
    };
    if !is_chat_mode {
        tool_defs.push(subagent_tool_def());
    }
    if !is_plan_mode && !is_chat_mode {
        tool_defs.extend(params.mcp.llm_tool_defs().await);
    }

    let mut system_prompt = {
        let p_paths = params.paths.clone();
        let p_db = Arc::clone(&params.db);
        let p_session = session.clone();
        let p_cwd = cwd_path.clone();
        let p_user = latest_user_text.clone();
        tokio::task::spawn_blocking(move || {
            build_system_prompt(&p_paths, &p_db, &p_session, &p_cwd, &p_user, is_plan_mode)
        })
        .await
        .unwrap_or_else(|_| {
            build_system_prompt(
                &params.paths,
                &params.db,
                &session,
                &cwd_path,
                &latest_user_text,
                is_plan_mode,
            )
        })
    };

    for iter in 0..MAX_AGENT_ITERATIONS {
        if *params.cancel_rx.borrow() {
            turn_error = Some("Cancelled".to_string());
            break;
        }

        // Drain any mid-run steering messages after iteration 0 without resetting prompt cache
        if iter > 0 {
            let mut steered = Vec::new();
            while let Ok(item) = params.steering_rx.try_recv() {
                steered.push(item);
            }
            if !steered.is_empty() {
                for (stext, satts) in steered {
                    let parts = build_user_parts(&stext, &satts);
                    llm_history.history.push(LlmMessage::User { parts });
                }
            }
        }

        // Shrink old tool outputs to keep context window crisp
        shrink_stale_tool_results(&mut llm_history.history, 8);

        let est_window = estimate_context_window(&effective_model_ref);
        session.context_size = est_window;
        let est_used = estimate_request_tokens(&system_prompt, &llm_history.history, &tool_defs);
        let compact_threshold = session
            .auto_compact_tokens
            .unwrap_or_else(|| (est_window * 80) / 100)
            .max(16_000);

        // Auto-compact older history into session.summary when threshold is exceeded
        if est_used > compact_threshold && llm_history.history.len() > 8 {
            let summarizer = Summarizer {
                http: &params.http,
                store: &store,
                model_ref: &effective_model_ref,
                cancel_rx: params.cancel_rx.clone(),
            };
            if let Ok(new_summary) = summarizer
                .compact_history(&session.summary, &mut llm_history.history)
                .await
            {
                let card_id = format!("compact-{assistant_id}-{iter}");
                show_compaction(&params, &sid, &assistant_id, &card_id, "completed", "Context compacted", &new_summary).await;
                session.summary = new_summary;
                session.updated_at = chrono::Utc::now().timestamp_millis();
                let _ = params.db.update_session_progress(&session);
                // Refresh system_prompt only when compaction actually changed session.summary
                let p_paths = params.paths.clone();
                let p_db = Arc::clone(&params.db);
                let p_session = session.clone();
                let p_cwd = cwd_path.clone();
                let p_user = latest_user_text.clone();
                if let Ok(rebuilt) = tokio::task::spawn_blocking(move || {
                    build_system_prompt(&p_paths, &p_db, &p_session, &p_cwd, &p_user, is_plan_mode)
                })
                .await
                {
                    system_prompt = rebuilt;
                }
            }
        }

        if params.active_session_id.lock().await.as_deref() == Some(sid.as_str()) {
            let model_short = effective_model_ref
                .rsplit('/')
                .next()
                .unwrap_or(&effective_model_ref);
            let _ = params.events.send(json!({
                "type": "update",
                "update": {
                    "sessionUpdate": "status",
                    "phase": if iter == 0 {
                        format!("Contacting {model_short}…")
                    } else {
                        format!("Planning next step ({})…", iter + 1)
                    },
                    "detail": &effective_model_ref,
                    "tone": "working"
                }
            }));
        }

        let req = LlmRequest {
            model: effective_model_ref.clone(),
            system_prompt: system_prompt.clone(),
            messages: llm_history.history.clone(),
            tools: tool_defs.clone(),
            thinking,
            max_tokens: 16_384,
        };

        // Stream LLM turn and emit real-time WS incremental chunks
        let is_viewed = params.active_session_id.lock().await.as_deref() == Some(sid.as_str());
        let events_tx = params.events.clone();
        let run_ref = Arc::clone(&params.run);
        let aid = assistant_id.clone();

        let (ui_tx, mut ui_rx) = mpsc::unbounded_channel::<StreamEvent>();
        let ui_pump = tokio::spawn(async move {
            while let Some(ev) = ui_rx.recv().await {
                match ev {
                    StreamEvent::TextDelta(chunk) => {
                        {
                            let mut live = run_ref.live_messages.lock().await;
                            if let Some(m) = live.iter_mut().find(|m| m.id == aid) {
                                m.text.push_str(&chunk);
                            }
                        }
                        if is_viewed {
                            let _ = events_tx.send(json!({
                                "type": "update",
                                "update": {
                                    "sessionUpdate": "agent_message_chunk",
                                    "content": { "type": "text", "text": chunk }
                                }
                            }));
                        }
                    }
                    StreamEvent::ThoughtDelta(chunk) => {
                        {
                            let mut live = run_ref.live_messages.lock().await;
                            if let Some(m) = live.iter_mut().find(|m| m.id == aid) {
                                m.thought.push_str(&chunk);
                            }
                        }
                        if is_viewed {
                            let _ = events_tx.send(json!({
                                "type": "update",
                                "update": {
                                    "sessionUpdate": "agent_thought_chunk",
                                    "content": { "type": "text", "text": chunk }
                                }
                            }));
                        }
                    }
                    _ => {}
                }
            }
        });

        let llm_res = stream_with_resilience(
            &params.http,
            &store,
            &effective_model_ref,
            &req,
            Duration::from_secs(STALL_TIMEOUT_SECS),
            params.cancel_rx.clone(),
            |ev| {
                if matches!(ev, StreamEvent::TextDelta(_) | StreamEvent::ThoughtDelta(_)) {
                    let _ = ui_tx.send(ev.clone());
                }
            },
        )
        .await;
        drop(ui_tx);
        let _ = ui_pump.await;

        let outcome = match llm_res {
            Ok(o) => o,
            Err(LlmError::Cancelled) => {
                turn_error = Some("Cancelled".to_string());
                break;
            }
            Err(LlmError::ContextTooLong { message, limit_hint }) => {
                if let Some(hint) = limit_hint.filter(|&h| h >= 8_192) {
                    session.context_size = hint;
                }
                if llm_history.history.len() > 6 && iter < MAX_AGENT_ITERATIONS - 1 {
                    let summarizer = Summarizer {
                        http: &params.http,
                        store: &store,
                        model_ref: &effective_model_ref,
                        cancel_rx: params.cancel_rx.clone(),
                    };
                    if let Ok(new_summary) = summarizer
                        .compact_history(&session.summary, &mut llm_history.history)
                        .await
                    {
                        let card_id = format!("compact-{assistant_id}-{iter}-overflow");
                        show_compaction(&params, &sid, &assistant_id, &card_id, "completed", "Context compacted", &new_summary).await;
                        session.summary = new_summary;
                        let _ = params.db.update_session_progress(&session);
                        continue;
                    }
                }
                turn_error = Some(message);
                break;
            }
            Err(err) => {
                turn_error = Some(err.message());
                break;
            }
        };

        // Record token usage & update live context gauge
        let used_tokens = if outcome.usage.input_tokens > 0 {
            outcome.usage.input_tokens + outcome.usage.output_tokens
        } else {
            est_used + estimate_tokens_str(&outcome.text)
        };
        session.context_used = used_tokens;
        session.total_input_tokens = session.total_input_tokens.saturating_add(outcome.usage.input_tokens);
        session.total_output_tokens = session.total_output_tokens.saturating_add(outcome.usage.output_tokens);
        session.total_cache_read = session.total_cache_read.saturating_add(outcome.usage.cache_read_tokens);
        session.updated_at = chrono::Utc::now().timestamp_millis();
        let _ = params.db.update_session_progress(&session);
        let _ = params.db.record_usage(&UsageEntry {
            session_id: sid.clone(),
            provider_id: outcome.provider_id.clone(),
            model_id: outcome.model_id.clone(),
            input_tokens: outcome.usage.input_tokens,
            output_tokens: outcome.usage.output_tokens,
            cache_read_tokens: outcome.usage.cache_read_tokens,
            duration_ms: outcome.duration_ms,
            first_token_ms: outcome.first_token_ms,
            status: "ok".to_string(),
            created_at: session.updated_at,
        });

        if params.active_session_id.lock().await.as_deref() == Some(sid.as_str()) {
            let _ = params.events.send(json!({
                "type": "update",
                "update": {
                    "sessionUpdate": "usage_update",
                    "used": session.context_used,
                    "size": session.context_size
                }
            }));
        }

        // If fallback/key rotation happened, append subtle note into thought trace
        if let Some(note) = outcome.switched_note {
            let mut live = params.run.live_messages.lock().await;
            if let Some(m) = live.iter_mut().find(|m| m.id == assistant_id) {
                if !m.thought.is_empty() && !m.thought.ends_with('\n') {
                    m.thought.push('\n');
                }
                m.thought.push_str(&format!("[Router] {note}\n"));
            }
        }

        llm_history.push(LlmMessage::Assistant {
            text: outcome.text.clone(),
            thought: outcome.thought.clone(),
            tool_calls: outcome.tool_calls.clone(),
        });

        save_transcript(&params.db, &sid, &assistant_id, &llm_history);

        // Persist assistant snapshot before running tools (crash-safe!)
        persist_live_assistant(&params.db, &sid, assistant_seq, &params.run, &assistant_id).await;

        if outcome.tool_calls.is_empty() {
            // Check if a steering message arrived during final text generation
            let mut steered_late = Vec::new();
            while let Ok(item) = params.steering_rx.try_recv() {
                steered_late.push(item);
            }
            if !steered_late.is_empty() {
                for (stext, satts) in steered_late {
                    let parts = build_user_parts(&stext, &satts);
                    llm_history.history.push(LlmMessage::User { parts });
                }
                continue;
            }
            // Evaluate Stop hooks (max 1 continuation nudge per turn to prevent infinite loops)
            if !stop_hook_nudged {
                if let StopHookDecision::Block { reason } =
                    run_stop_hooks(&params.paths, &cwd_path, &outcome.text).await
                {
                    stop_hook_nudged = true;
                    llm_history.push(LlmMessage::User {
                        parts: vec![LlmContentPart::Text(format!(
                            "[Stop Hook Required Action]\n{reason}"
                        ))],
                    });
                    continue;
                }
            }
            break;
        }

        // Execute tool calls: batch contiguous spawn_subagent or read-only calls concurrently, others sequentially
        let mut idx = 0usize;
        while idx < outcome.tool_calls.len() {
            if *params.cancel_rx.borrow() {
                turn_error = Some("Cancelled".to_string());
                break;
            }

            let tc = &outcome.tool_calls[idx];
            if tc.name == "spawn_subagent" {
                let start = idx;
                while idx < outcome.tool_calls.len() && outcome.tool_calls[idx].name == "spawn_subagent" {
                    idx += 1;
                }
                let batch = &outcome.tool_calls[start..idx];
                for call in batch {
                    let role = call.arguments["role"].as_str().unwrap_or("Subagent");
                    let raw_in = serde_json::to_string_pretty(&call.arguments).unwrap_or_default();
                    upsert_tool_card(
                        &params.run,
                        &assistant_id,
                        &params.events,
                        &params.active_session_id,
                        &sid,
                        ToolCallState {
                            tool_call_id: call.id.clone(),
                            name: call.name.clone(),
                            title: format!("Subagent [{role}]"),
                            status: "in_progress".to_string(),
                            kind: "subagent".to_string(),
                            raw_input: raw_in,
                            raw_output: String::new(),
                        },
                    )
                    .await;
                }
                let futs = batch.iter().map(|call| {
                    let pctx = SubagentParentCtx {
                        session_id: sid.clone(),
                        message_id: assistant_id.clone(),
                        tool_call_id: call.id.clone(),
                        cwd: cwd_path.clone(),
                        paths: params.paths.clone(),
                        db: Arc::clone(&params.db),
                        http: params.http.clone(),
                        events: params.events.clone(),
                        active_session_id: Arc::clone(&params.active_session_id),
                        run: Arc::clone(&params.run),
                        auto_approve: Arc::clone(&params.auto_approve),
                        permission_mode: perm_mode,
                        parent_plan_mode: is_plan_mode,
                        default_model_ref: effective_model_ref.clone(),
                        pinned_subagent_model_ref: session.subagent_model_ref.clone(),
                        thinking,
                        cancel_rx: params.cancel_rx.clone(),
                    };
                    let args = call.arguments.clone();
                    async move { run_subagent_tool(&args, pctx).await }
                });
                let results = join_all(futs).await;
                for (call, res) in batch.iter().zip(results.into_iter()) {
                    commit_tool_outcome(
                        &params,
                        &sid,
                        assistant_seq,
                        &assistant_id,
                        call,
                        res,
                        &mut llm_history,
                    )
                    .await;
                }
            } else if tc.name != "ask_user" && is_read_only_tool(&tc.name, &tc.arguments) {
                let start = idx;
                while idx < outcome.tool_calls.len()
                    && outcome.tool_calls[idx].name != "ask_user"
                    && is_read_only_tool(&outcome.tool_calls[idx].name, &outcome.tool_calls[idx].arguments)
                {
                    idx += 1;
                }
                let batch = &outcome.tool_calls[start..idx];

                // Publish tool_call in_progress cards for whole read-only batch
                for call in batch {
                    let title = tool_display_title(&call.name, &call.arguments);
                    let raw_in = serde_json::to_string_pretty(&call.arguments).unwrap_or_default();
                    upsert_tool_card(
                        &params.run,
                        &assistant_id,
                        &params.events,
                        &params.active_session_id,
                        &sid,
                        ToolCallState {
                            tool_call_id: call.id.clone(),
                            name: call.name.clone(),
                            title,
                            status: "in_progress".to_string(),
                            kind: "read".to_string(),
                            raw_input: raw_in,
                            raw_output: String::new(),
                        },
                    )
                    .await;
                }

                // Run read-only batch in parallel (including android_device_info via Reverse-RPC)
                let futs = batch.iter().map(|call| {
                    let device_bridge = Arc::clone(&params.device_bridge);
                    let cancel_rx = params.cancel_rx.clone();
                    let ctx = ToolContext {
                        session_id: sid.clone(),
                        message_id: assistant_id.clone(),
                        tool_call_id: call.id.clone(),
                        cwd: cwd_path.clone(),
                        db: Arc::clone(&params.db),
                        paths: params.paths.clone(),
                        secrets: secrets.clone(),
                        full_access: perm_mode == PermissionMode::FullAccess,
                        cancel_rx: cancel_rx.clone(),
                        tool_outputs: Arc::clone(&params.run.tool_outputs),
                        verifications: Arc::clone(&params.run.verifications),
                    };
                    let name = call.name.clone();
                    let args = call.arguments.clone();
                    async move {
                        if name.starts_with("android_") {
                            device_bridge.execute_device_tool(&name, &args, cancel_rx).await
                        } else {
                            execute_tool(&name, &args, &ctx).await
                        }
                    }
                });
                let results = join_all(futs).await;

                for (call, res) in batch.iter().zip(results.into_iter()) {
                    commit_tool_outcome(
                        &params,
                        &sid,
                        assistant_seq,
                        &assistant_id,
                        call,
                        res,
                        &mut llm_history,
                    )
                    .await;
                }
            } else {
                // Sequential execution with permission gating or ask_user prompt
                let call = &outcome.tool_calls[idx];
                idx += 1;

                let title = tool_display_title(&call.name, &call.arguments);
                let raw_in = serde_json::to_string_pretty(&call.arguments).unwrap_or_default();
                upsert_tool_card(
                    &params.run,
                    &assistant_id,
                    &params.events,
                    &params.active_session_id,
                    &sid,
                    ToolCallState {
                        tool_call_id: call.id.clone(),
                        name: call.name.clone(),
                        title: title.clone(),
                        status: "in_progress".to_string(),
                        kind: "tool".to_string(),
                        raw_input: raw_in.clone(),
                        raw_output: String::new(),
                    },
                )
                .await;

                if call.name == "ask_user" {
                    let res = handle_ask_user(&params, &sid, call).await;
                    commit_tool_outcome(
                        &params,
                        &sid,
                        assistant_seq,
                        &assistant_id,
                        call,
                        res,
                        &mut llm_history,
                    )
                    .await;
                    continue;
                }

                // Hard guard in Plan mode
                if is_plan_mode && !is_read_only_tool(&call.name, &call.arguments) {
                    let res = ToolExecResult::err(
                        "plan",
                        title,
                        "Plan mode is read-only. Switch to Code mode (/code) before modifying files or running shell commands.",
                    );
                    commit_tool_outcome(
                        &params,
                        &sid,
                        assistant_seq,
                        &assistant_id,
                        call,
                        res,
                        &mut llm_history,
                    )
                    .await;
                    continue;
                }

                // PreToolUse hook (can block or rewrite tool arguments)
                let effective_args = match run_pre_tool_hooks(
                    &params.paths,
                    &cwd_path,
                    &call.name,
                    &call.arguments,
                )
                .await
                {
                    PreHookDecision::Block { reason } => {
                        let res = ToolExecResult::err(
                            "hook",
                            title,
                            format!("Blocked by PreToolUse hook: {reason}"),
                        );
                        commit_tool_outcome(
                            &params,
                            &sid,
                            assistant_seq,
                            &assistant_id,
                            call,
                            res,
                            &mut llm_history,
                        )
                        .await;
                        continue;
                    }
                    PreHookDecision::Allow { updated_input } => {
                        updated_input.unwrap_or_else(|| call.arguments.clone())
                    }
                };

                // Permission check
                let risk = tool_risk(&call.name, &effective_args);
                let auto_approve = *params.auto_approve.lock().unwrap_or_else(|e| e.into_inner());
                // Read the mode per call so a change made mid-turn takes effect.
                let live_mode = params
                    .db
                    .get_session(&sid)
                    .ok()
                    .flatten()
                    .map_or(perm_mode, |s| PermissionMode::from_str(&s.permission_mode));
                let needs_approval = should_ask_permission(live_mode, auto_approve, risk);
                if needs_approval {
                    let eff_raw = serde_json::to_string_pretty(&effective_args).unwrap_or_else(|_| raw_in.clone());
                    match request_tool_approval(&params, &sid, &title, &call.name, &eff_raw).await {
                        ApprovalOutcome::AllowOnce => {}
                        ApprovalOutcome::AllowAlways => {
                            if let Ok(mut aa) = params.auto_approve.lock() {
                                *aa = true;
                            }
                        }
                        ApprovalOutcome::Deny => {
                            let res = ToolExecResult::err(
                                "permission",
                                title,
                                "User denied permission for this tool call.",
                            );
                            commit_tool_outcome(
                                &params,
                                &sid,
                                assistant_seq,
                                &assistant_id,
                                call,
                                res,
                                &mut llm_history,
                            )
                            .await;
                            continue;
                        }
                        ApprovalOutcome::Cancelled => {
                            turn_error = Some("Cancelled".to_string());
                            break;
                        }
                    }
                }

                let mut res = if call.name.starts_with("mcp__") {
                    params
                        .mcp
                        .call_qualified_tool(&call.name, &effective_args)
                        .await
                } else if call.name.starts_with("android_") {
                    params
                        .device_bridge
                        .execute_device_tool(&call.name, &effective_args, params.cancel_rx.clone())
                        .await
                } else {
                    let ctx = ToolContext {
                        session_id: sid.clone(),
                        message_id: assistant_id.clone(),
                        tool_call_id: call.id.clone(),
                        cwd: cwd_path.clone(),
                        db: Arc::clone(&params.db),
                        paths: params.paths.clone(),
                        secrets: secrets.clone(),
                        full_access: perm_mode == PermissionMode::FullAccess,
                        cancel_rx: params.cancel_rx.clone(),
                        tool_outputs: Arc::clone(&params.run.tool_outputs),
                        verifications: Arc::clone(&params.run.verifications),
                    };
                    execute_tool(&call.name, &effective_args, &ctx).await
                };

                // PostToolUse hook feedback
                if let Some(hook_note) = run_post_tool_hooks(
                    &params.paths,
                    &cwd_path,
                    &call.name,
                    &effective_args,
                    &res.output,
                    res.ok,
                )
                .await
                {
                    res.output.push_str(&format!("\n\n[PostToolUse Hook]\n{hook_note}"));
                }

                commit_tool_outcome(
                    &params,
                    &sid,
                    assistant_seq,
                    &assistant_id,
                    call,
                    res,
                    &mut llm_history,
                )
                .await;
            }
        }
    }

    save_transcript(&params.db, &sid, &assistant_id, &llm_history);

    // Append concise verification summary if build/test/lint commands ran during this turn
    let verifs = params
        .run
        .verifications
        .lock()
        .map(|v| v.clone())
        .unwrap_or_default();
    if !verifs.is_empty() && turn_error.is_none() {
        let mut summary_lines = vec!["\n\n---\n**Verification checks**".to_string()];
        for v in verifs.iter().take(8) {
            let status = if v.stale {
                "STALE (edited after check)"
            } else if v.passed {
                "PASSED"
            } else {
                "FAILED"
            };
            summary_lines.push(format!("- `{}` — **{}** (exit {})", v.command, status, v.exit_code));
        }
        let block = summary_lines.join("\n");
        {
            let mut live = params.run.live_messages.lock().await;
            if let Some(m) = live.iter_mut().find(|m| m.id == assistant_id) {
                m.text.push_str(&block);
            }
        }
        if params.active_session_id.lock().await.as_deref() == Some(sid.as_str()) {
            let _ = params.events.send(json!({
                "type": "update",
                "update": {
                    "sessionUpdate": "agent_message_chunk",
                    "content": { "type": "text", "text": block }
                }
            }));
        }
    }

    // Extract any <skill_proposal> tags and broadcast pending skill updates
    finalize_turn_skill_proposals(
        &params.paths,
        &sid,
        &params.run,
        &assistant_id,
        &params.events,
    )
    .await;

    // Finalize assistant message
    {
        let mut live = params.run.live_messages.lock().await;
        if let Some(m) = live.iter_mut().find(|m| m.id == assistant_id) {
            m.streaming = false;
            settle_unfinished_tools(m);
            if let Some(ref err) = turn_error {
                m.error = Some(err.clone());
            }
        }
    }
    persist_live_assistant(&params.db, &sid, assistant_seq, &params.run, &assistant_id).await;

    session.updated_at = chrono::Utc::now().timestamp_millis();
    let _ = params.db.update_session_progress(&session);

    if let Some(err) = turn_error {
        Err(err)
    } else {
        Ok(session)
    }
}

pub(crate) enum ApprovalOutcome {
    AllowOnce,
    AllowAlways,
    Deny,
    Cancelled,
}

pub(crate) fn should_ask_permission(mode: PermissionMode, auto_approve: bool, risk: ToolRisk) -> bool {
    if risk == ToolRisk::Destructive {
        return mode != PermissionMode::FullAccess;
    }
    match mode {
        PermissionMode::FullAuto | PermissionMode::FullAccess => false,
        // An earlier "Always allow" never overrides Confirm All.
        PermissionMode::ConfirmAll => risk != ToolRisk::ReadOnly,
        PermissionMode::ConfirmRisky => {
            !auto_approve && matches!(risk, ToolRisk::WorkspaceWrite | ToolRisk::Shell)
        }
    }
}

async fn request_tool_approval(
    params: &RunParams,
    sid: &str,
    title: &str,
    tool_name: &str,
    detail: &str,
) -> ApprovalOutcome {
    request_tool_approval_raw(
        &params.run,
        &params.events,
        &params.cancel_rx,
        sid,
        title,
        tool_name,
        detail,
    )
    .await
}

pub(crate) async fn request_tool_approval_raw(
    run: &Arc<SessionRun>,
    events: &broadcast::Sender<Value>,
    cancel_rx_src: &watch::Receiver<bool>,
    sid: &str,
    title: &str,
    tool_name: &str,
    detail: &str,
) -> ApprovalOutcome {
    let rpc_id_str = format!("perm-{}", &uuid::Uuid::new_v4().to_string()[..10]);
    let req = PendingPermission {
        rpc_id: Value::String(rpc_id_str.clone()),
        rpc_id_str: rpc_id_str.clone(),
        session_id: sid.to_string(),
        tool_title: title.to_string(),
        tool_name: tool_name.to_string(),
        tool_detail: detail.chars().take(1800).collect(),
        options: vec![
            PermissionOption {
                option_id: "allow_once".to_string(),
                name: "Allow once".to_string(),
                kind: "allow_once".to_string(),
            },
            PermissionOption {
                option_id: "allow_always".to_string(),
                name: "Always allow".to_string(),
                kind: "allow_always".to_string(),
            },
            PermissionOption {
                option_id: "deny".to_string(),
                name: "Deny".to_string(),
                kind: "reject_once".to_string(),
            },
        ],
        created_at: chrono::Utc::now().timestamp_millis(),
    };

    let (tx, rx) = oneshot::channel();
    run.pending_permissions
        .lock()
        .await
        .insert(rpc_id_str.clone(), req.clone());
    run.permission_waiters
        .lock()
        .await
        .insert(rpc_id_str.clone(), tx);

    let _ = events.send(json!({
        "type": "permission_request",
        "request": req
    }));

    let mut cancel_rx = cancel_rx_src.clone();
    let choice = tokio::select! {
        biased;
        _ = async {
            while !*cancel_rx.borrow() {
                if cancel_rx.changed().await.is_err() {
                    std::future::pending::<()>().await;
                }
            }
        } => {
            run.pending_permissions.lock().await.remove(&rpc_id_str);
            run.permission_waiters.lock().await.remove(&rpc_id_str);
            return ApprovalOutcome::Cancelled;
        }
        res = rx => res.unwrap_or_else(|_| "deny".to_string()),
    };

    let _ = events.send(json!({
        "type": "permission_resolved",
        "rpc_id": rpc_id_str
    }));

    match choice.as_str() {
        "allow_always" => ApprovalOutcome::AllowAlways,
        "allow_once" => ApprovalOutcome::AllowOnce,
        _ => ApprovalOutcome::Deny,
    }
}

async fn handle_ask_user(
    params: &RunParams,
    sid: &str,
    call: &crate::engine::llm::LlmToolCall,
) -> ToolExecResult {
    let question = call
        .arguments
        .get("question")
        .and_then(Value::as_str)
        .unwrap_or("Choose an option")
        .trim()
        .to_string();
    let opts: Vec<String> = call
        .arguments
        .get("options")
        .and_then(Value::as_array)
        .map(|a| {
            a.iter()
                .filter_map(|v| v.as_str().map(|s| s.trim().to_string()))
                .filter(|s| !s.is_empty())
                .take(5)
                .collect()
        })
        .unwrap_or_else(|| vec!["Continue".to_string(), "Cancel".to_string()]);

    let rpc_id_str = format!("ask-{}", &uuid::Uuid::new_v4().to_string()[..10]);
    let perm_options: Vec<PermissionOption> = opts
        .iter()
        .enumerate()
        .map(|(i, label)| PermissionOption {
            option_id: format!("opt_{i}"),
            name: if i == 0 {
                format!("{label} (Recommended)")
            } else {
                label.clone()
            },
            kind: "allow_once".to_string(),
        })
        .collect();

    let req = PendingPermission {
        rpc_id: Value::String(rpc_id_str.clone()),
        rpc_id_str: rpc_id_str.clone(),
        session_id: sid.to_string(),
        tool_title: "Question from Sevensins".to_string(),
        tool_name: "ask_user".to_string(),
        tool_detail: question.clone(),
        options: perm_options.clone(),
        created_at: chrono::Utc::now().timestamp_millis(),
    };

    let (tx, rx) = oneshot::channel();
    params
        .run
        .pending_permissions
        .lock()
        .await
        .insert(rpc_id_str.clone(), req.clone());
    params
        .run
        .permission_waiters
        .lock()
        .await
        .insert(rpc_id_str.clone(), tx);

    let _ = params.events.send(json!({
        "type": "permission_request",
        "request": req
    }));

    let mut cancel_rx = params.cancel_rx.clone();
    let chosen_id = tokio::select! {
        biased;
        _ = async {
            while !*cancel_rx.borrow() {
                if cancel_rx.changed().await.is_err() {
                    std::future::pending::<()>().await;
                }
            }
        } => {
            params.run.pending_permissions.lock().await.remove(&rpc_id_str);
            params.run.permission_waiters.lock().await.remove(&rpc_id_str);
            return ToolExecResult::err("question", "Question cancelled", "User cancelled turn while question was open.");
        }
        res = rx => res.unwrap_or_default(),
    };

    let _ = params.events.send(json!({
        "type": "permission_resolved",
        "rpc_id": rpc_id_str
    }));

    let chosen_label = perm_options
        .iter()
        .find(|o| o.option_id == chosen_id)
        .map(|o| o.name.clone())
        .unwrap_or(chosen_id);

    ToolExecResult::ok(
        "question",
        format!("Answered: {chosen_label}"),
        format!("User answered question '{question}' with: {chosen_label}"),
    )
}

async fn commit_tool_outcome(
    params: &RunParams,
    sid: &str,
    assistant_seq: i64,
    assistant_id: &str,
    call: &crate::engine::llm::LlmToolCall,
    res: ToolExecResult,
    llm_history: &mut Transcript,
) {
    let status = if res.ok { "completed" } else { "failed" }.to_string();
    let raw_in = serde_json::to_string_pretty(&call.arguments).unwrap_or_default();

    if let Some(entries) = res.plan_update.clone() {
        {
            let mut live = params.run.live_messages.lock().await;
            if let Some(m) = live.iter_mut().find(|m| m.id == assistant_id) {
                m.plan = entries.clone();
            }
        }
        if params.active_session_id.lock().await.as_deref() == Some(sid) {
            let _ = params.events.send(json!({
                "type": "update",
                "update": {
                    "sessionUpdate": "plan",
                    "entries": entries
                }
            }));
        }
    }

    upsert_tool_card(
        &params.run,
        assistant_id,
        &params.events,
        &params.active_session_id,
        sid,
        ToolCallState {
            tool_call_id: call.id.clone(),
            name: call.name.clone(),
            title: res.title.clone(),
            status,
            kind: res.kind.to_string(),
            raw_input: raw_in,
            raw_output: res.output.clone(),
        },
    )
    .await;

    persist_live_assistant(&params.db, sid, assistant_seq, &params.run, assistant_id).await;

    llm_history.push(LlmMessage::ToolResult {
        tool_call_id: call.id.clone(),
        tool_name: call.name.clone(),
        content: res.output,
        is_error: !res.ok,
    });
    save_transcript(&params.db, sid, assistant_id, llm_history);
}

/// A finished turn must not leave tools looking busy (cancel, error, denial).
fn settle_unfinished_tools(message: &mut ChatMessage) {
    for tool in &mut message.tools {
        if matches!(tool.status.as_str(), "in_progress" | "running" | "pending") {
            tool.status = "cancelled".to_string();
        }
    }
}

/// Adds or updates the compaction card on the live assistant message.
async fn show_compaction(
    params: &RunParams,
    sid: &str,
    assistant_id: &str,
    card_id: &str,
    status: &str,
    title: &str,
    summary: &str,
) {
    let card = compaction_card(card_id, status, title, summary);
    {
        let mut live = params.run.live_messages.lock().await;
        if let Some(m) = live.iter_mut().find(|m| m.id == assistant_id) {
            match m.tools.iter_mut().find(|t| t.tool_call_id == card_id) {
                Some(slot) => *slot = card.clone(),
                None => m.tools.push(card.clone()),
            }
        }
    }
    if params.active_session_id.lock().await.as_deref() == Some(sid) {
        let _ = params.events.send(serde_json::json!({
            "type": "update",
            "update": {
                "sessionUpdate": "tool_call_update",
                "toolCallId": card.tool_call_id,
                "name": card.name,
                "title": card.title,
                "status": card.status,
                "kind": card.kind,
                "rawOutput": card.raw_output
            }
        }));
    }
}

fn save_transcript(db: &EngineDb, sid: &str, assistant_id: &str, transcript: &Transcript) {
    if !transcript.has_tool_activity() {
        return;
    }
    if let Err(e) = db.save_transcript(sid, assistant_id, &transcript.turn) {
        tracing::warn!("{e}");
    }
}

async fn upsert_tool_card(
    run: &Arc<SessionRun>,
    assistant_id: &str,
    events: &broadcast::Sender<Value>,
    active_session_id: &Arc<Mutex<Option<String>>>,
    sid: &str,
    card: ToolCallState,
) {
    {
        let mut live = run.live_messages.lock().await;
        if let Some(m) = live.iter_mut().find(|m| m.id == assistant_id) {
            if let Some(existing) = m
                .tools
                .iter_mut()
                .find(|t| t.tool_call_id == card.tool_call_id)
            {
                *existing = card.clone();
            } else {
                m.tools.push(card.clone());
            }
        }
    }
    if active_session_id.lock().await.as_deref() == Some(sid) {
        let _ = events.send(json!({
            "type": "update",
            "update": {
                "sessionUpdate": "tool_call_update",
                "toolCallId": card.tool_call_id,
                "name": card.name,
                "title": card.title,
                "status": card.status,
                "kind": card.kind,
                "rawInput": card.raw_input,
                "rawOutput": card.raw_output
            }
        }));
    }
}

async fn persist_live_assistant(
    db: &Arc<EngineDb>,
    sid: &str,
    seq: i64,
    run: &Arc<SessionRun>,
    assistant_id: &str,
) {
    let snapshot = {
        let live = run.live_messages.lock().await;
        live.iter().find(|m| m.id == assistant_id).cloned()
    };
    if let Some(msg) = snapshot {
        let _ = db.upsert_message(sid, seq, &msg);
    }
}

pub fn build_system_prompt(
    paths: &DaemonPaths,
    db: &EngineDb,
    session: &NativeSessionRecord,
    cwd: &Path,
    latest_user_text: &str,
    is_plan_mode: bool,
) -> String {
    let is_chat_mode = session.mode == "chat";
    let mut prompt = String::with_capacity(4096);
    if is_chat_mode {
        prompt.push_str(
            "You are Sevensins Native Engine in fast CHAT mode.\n\
             Have a direct, helpful, technically sharp conversation without invoking repository or shell tools.\n\
             If the user asks to edit files or run commands, suggest switching the mode chip to Code.\n\n",
        );
    } else {
        prompt.push_str(
            "You are Sevensins Native Engine, a high-capability Linux coding and engineering agent running directly inside a real Linux container on Android.\n\
             Work methodically: inspect relevant files before editing, use atomic tools (edit_file, apply_patch, write_file) instead of printing large files when edits are requested, and verify changes with real build/test commands when available.\n\
             Never claim code builds or passes tests unless you actually ran the verification command in this session.\n\n",
        );
    }

    prompt.push_str(&format!(
        "## Runtime Environment\n- Workspace (cwd): {}\n- Mode: {}\n- Permission policy: {}\n- Platform: Linux ({})\n",
        cwd.display(),
        if is_chat_mode {
            "CHAT (fast conversational, no tools)"
        } else if is_plan_mode {
            "PLAN (read-only exploration & planning)"
        } else {
            "CODE (full read/write/shell tools)"
        },
        session.permission_mode,
        std::env::consts::ARCH
    ));

    if is_plan_mode {
        prompt.push_str(
            "- PLAN MODE ACTIVE: Only read-only tools are available. Investigate the codebase and produce a crisp, concrete execution plan using update_plan.\n",
        );
    }

    let caveman_mode = crate::config::load_daemon_prefs(paths)
        .last_config
        .get("caveman")
        .map(|s| s.as_str())
        .unwrap_or("off")
        .to_string();
    match caveman_mode.as_str() {
        "lite" => prompt.push_str(
            "\n## Output Style: Caveman Lite\nKeep replies tight and direct. Skip filler, pleasantries, and restating the prompt. Keep full technical clarity and exact code/commands.\n",
        ),
        "full" => prompt.push_str(
            "\n## Output Style: Caveman Full (Token-Saving)\nBe terse and high-signal (~50% fewer output tokens). Drop fluff, transitions, and hedges. Prefer short fragments and crisp bullet points while keeping code, paths, and commands exact.\n",
        ),
        "ultra" => prompt.push_str(
            "\n## Output Style: Caveman Ultra (Maximum Token Saving)\nTelegraphic technical shorthand only. Minimum words, zero filler, bullets/fragments, exact code and commands only.\n",
        ),
        _ => {}
    }

    // Inject Active Agent Profile (SOUL.md, AGENTS.md, profile memory, profile skills & self-learning)
    let profile_block = crate::profiles::build_profile_prompt_block(paths, latest_user_text);
    if !profile_block.is_empty() {
        prompt.push_str(&profile_block);
    }

    // Load project instructions (AGENTS.md / CLAUDE.md) if present
    for fname in ["AGENTS.md", "CLAUDE.md"] {
        let p = cwd.join(fname);
        if p.is_file() {
            if let Ok(raw) = fs::read_to_string(&p) {
                let clipped: String = raw.chars().take(6000).collect();
                if !clipped.trim().is_empty() {
                    prompt.push_str(&format!("\n## Project Instructions ({fname})\n{clipped}\n"));
                }
            }
        }
    }

    // Inject global legacy memories (from Settings -> Global Memory)
    let legacy_mem = load_memories(paths);
    if legacy_mem.enabled && !legacy_mem.items.is_empty() {
        prompt.push_str("\n## Persistent User Memories\n");
        for item in legacy_mem.items.iter().take(24) {
            prompt.push_str(&format!("- {}\n", item.text.trim()));
        }
    }

    // Inject structured SQLite memories (global + current project, honoring triggers)
    if let Ok(structured) = db.list_memories(Some(&cwd.to_string_lossy())) {
        let query_lower = latest_user_text.to_ascii_lowercase();
        let active_mems: Vec<_> = structured
            .into_iter()
            .filter(|m| {
                if !m.only_when_triggered || m.pinned {
                    return true;
                }
                m.triggers
                    .iter()
                    .any(|t| !t.is_empty() && query_lower.contains(&t.to_ascii_lowercase()))
            })
            .take(24)
            .collect();
        if !active_mems.is_empty() {
            prompt.push_str("\n## Structured Memories\n");
            for m in active_mems {
                prompt.push_str(&format!("- [{}|{}] {}\n", m.folder, m.scope, m.content));
            }
        }
    }

    if !session.pinned_instructions.trim().is_empty() {
        prompt.push_str(&format!(
            "\n## Pinned Session Instructions\n{}\n",
            session.pinned_instructions.trim()
        ));
    }

    if !session.summary.trim().is_empty() {
        prompt.push_str(&format!(
            "\n## Compacted Conversation Summary\n{}\n",
            session.summary.trim()
        ));
    }

    // Skip workspace skills catalog & repository symbol walk in fast CHAT mode (tools are disabled)
    if !is_chat_mode {
        // Inject compact available skills catalog (full SKILL.md loaded on demand via load_skill)
        let skills = list_available_skills(paths, cwd);
        if !skills.is_empty() {
            prompt.push_str("\n## Available Skills (call load_skill to read full instructions)\n");
            for sk in skills.iter().take(24) {
                prompt.push_str(&format!("- `{}` ({}): {}\n", sk.name, sk.source, sk.description));
            }
        }

        // Inject compact Aider-style Repo Map so the agent sees project symbols immediately
        let repo_map = build_repo_map(cwd, cwd, 2800);
        if !repo_map.trim().is_empty() {
            prompt.push_str("\n## Workspace Repo Map\n");
            prompt.push_str(&repo_map);
        }
    }

    prompt
}

pub(crate) fn build_user_parts(text: &str, attachments: &[AttachmentRef]) -> Vec<LlmContentPart> {
    let mut parts = Vec::new();
    let mut notes = Vec::new();

    for att in attachments {
        let orig_path = Path::new(&att.path);
        if att.kind == "IMAGE" {
            let (inline_path, inline_mime) = att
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
                    (p, m)
                })
                .unwrap_or((orig_path, att.mime_type.as_str()));
            let size = fs::metadata(inline_path).map(|m| m.len()).unwrap_or(u64::MAX);
            if size <= 8 * 1024 * 1024 {
                if let Ok(bytes) = fs::read(inline_path) {
                    let encoded = base64::engine::general_purpose::STANDARD.encode(bytes);
                    parts.push(LlmContentPart::ImageBase64 {
                        mime_type: inline_mime.to_string(),
                        data: encoded,
                    });
                    notes.push(format!("- [image] {} -> {} (original HD)", att.name, att.path));
                    continue;
                }
            }
        }
        let label = if att.kind.eq_ignore_ascii_case("VIDEO") || att.mime_type.starts_with("video/") {
            "video"
        } else {
            "file"
        };
        notes.push(format!("- [{label}] {} -> {}", att.name, att.path));
    }

    let body = if notes.is_empty() {
        text.to_string()
    } else if text.trim().is_empty() {
        format!("Attached files:\n{}", notes.join("\n"))
    } else {
        format!("{text}\n\n[Attached files]\n{}", notes.join("\n"))
    };

    parts.push(LlmContentPart::Text(body));
    parts
}

fn estimate_request_tokens(
    system: &str,
    messages: &[LlmMessage],
    tools: &[crate::engine::llm::LlmToolDef],
) -> u64 {
    let mut total = estimate_tokens_str(system) + 256;
    for t in tools {
        total += estimate_tokens_str(&t.name)
            + estimate_tokens_str(&t.description)
            + estimate_tokens_str(&t.parameters.to_string());
    }
    for m in messages {
        match m {
            LlmMessage::User { parts } => {
                for p in parts {
                    match p {
                        LlmContentPart::Text(t) => total += estimate_tokens_str(t),
                        LlmContentPart::ImageBase64 { .. } => total += 1024,
                    }
                }
            }
            LlmMessage::Assistant {
                text,
                thought,
                tool_calls,
            } => {
                total += estimate_tokens_str(text) + estimate_tokens_str(thought);
                for tc in tool_calls {
                    total += estimate_tokens_str(&tc.name)
                        + estimate_tokens_str(&tc.arguments.to_string());
                }
            }
            LlmMessage::ToolResult { content, .. } => {
                total += estimate_tokens_str(content);
            }
        }
    }
    total
}

struct ExternalPromptBundle {
    full_prompt: String,
    compact_prompt: String,
    context_hash: u64,
}

/// Builds both a full shared-context envelope and a compact follow-up prompt (for already-warm
/// ACP sessions whose static context hash hasn't changed), so Agy & OpenCode Infinite don't
/// re-send ~5 KB of SOUL.md/AGENTS.md/memories on every turn while still picking up edits &
/// cross-model handoffs immediately.
fn build_external_prompt_bundle(
    paths: &DaemonPaths,
    db: &Arc<EngineDb>,
    session: &NativeSessionRecord,
    cwd: &Path,
    initial_ui_msgs: &[ChatMessage],
    last_synced_msg_count: usize,
    latest_user_text: &str,
) -> ExternalPromptBundle {
    let mut static_ctx = String::new();

    // 1) Active Agent Profile (SOUL.md, AGENTS.md, profile memory & skills + self-learning rule)
    let profile_block = crate::profiles::build_profile_prompt_block(paths, latest_user_text);
    if !profile_block.trim().is_empty() {
        static_ctx.push_str(profile_block.trim());
        static_ctx.push('\n');
    }

    // 2) Caveman output style
    let ext_prefs = crate::config::load_daemon_prefs(paths);
    let caveman_mode = ext_prefs
        .last_config
        .get("caveman")
        .map(|s| s.as_str())
        .unwrap_or("off");
    match caveman_mode {
        "lite" => static_ctx.push_str("\n[Output style: Caveman Lite — tight, direct, zero filler.]\n"),
        "full" => static_ctx.push_str("\n[Output style: Caveman Full — terse, high-signal fragments, exact code/paths.]\n"),
        "ultra" => static_ctx.push_str("\n[Output style: Caveman Ultra — telegraphic shorthand, exact code/commands only.]\n"),
        _ => {}
    }

    // 3) Workspace AGENTS.md
    let ws_agents = cwd.join("AGENTS.md");
    if ws_agents.is_file() {
        if let Ok(raw) = fs::read_to_string(&ws_agents) {
            let clipped: String = raw.trim().chars().take(3500).collect();
            if !clipped.is_empty() {
                static_ctx.push_str(&format!("\n### Workspace AGENTS.md\n{clipped}\n"));
            }
        }
    }

    // 4) Structured Memories (global + project)
    if let Ok(structured) = db.list_memories(Some(&cwd.to_string_lossy())) {
        let query_lower = latest_user_text.to_ascii_lowercase();
        let active_mems: Vec<_> = structured
            .into_iter()
            .filter(|m| {
                if !m.only_when_triggered || m.pinned {
                    return true;
                }
                m.triggers
                    .iter()
                    .any(|t| !t.is_empty() && query_lower.contains(&t.to_ascii_lowercase()))
            })
            .take(16)
            .collect();
        if !active_mems.is_empty() {
            static_ctx.push_str("\n### Shared Memories\n");
            for m in active_mems {
                static_ctx.push_str(&format!("- [{}|{}] {}\n", m.folder, m.scope, m.content));
            }
        }
    }

    // 5) Pinned session instructions & compaction summary
    if !session.pinned_instructions.trim().is_empty() {
        static_ctx.push_str(&format!(
            "\n### Pinned Session Instructions\n{}\n",
            session.pinned_instructions.trim()
        ));
    }
    if !session.summary.trim().is_empty() {
        static_ctx.push_str(&format!(
            "\n### Conversation Summary\n{}\n",
            session.summary.trim()
        ));
    }

    let mut hasher = DefaultHasher::new();
    static_ctx.hash(&mut hasher);
    let context_hash = hasher.finish();

    // 6) Cross-Model Handoff: prior turns completed by other models since last_synced_msg_count
    let mut handoff_ctx = String::new();
    let prior_end = initial_ui_msgs.len().saturating_sub(1);
    if prior_end > last_synced_msg_count {
        let missed = &initial_ui_msgs[last_synced_msg_count..prior_end];
        if !missed.is_empty() {
            handoff_ctx.push_str("### Cross-Model Session Handoff (completed by another model in this same chat)\n");
            for msg in missed.iter().rev().take(12).rev() {
                let role = if msg.role == "USER" { "User" } else { "Assistant" };
                let body: String = msg.text.trim().chars().take(700).collect();
                if !body.is_empty() {
                    handoff_ctx.push_str(&format!("- **{role}**: {body}\n"));
                } else if !msg.tools.is_empty() {
                    let tnames: Vec<&str> = msg.tools.iter().take(6).map(|t| t.name.as_str()).collect();
                    handoff_ctx.push_str(&format!("- **{role} ran tools**: {}\n", tnames.join(", ")));
                }
            }
        }
    }

    let full_ctx = match (static_ctx.trim().is_empty(), handoff_ctx.trim().is_empty()) {
        (true, true) => String::new(),
        (false, true) => static_ctx.trim().to_string(),
        (true, false) => handoff_ctx.trim().to_string(),
        (false, false) => format!("{}\n\n{}", static_ctx.trim(), handoff_ctx.trim()),
    };

    let full_prompt = if full_ctx.is_empty() {
        latest_user_text.to_string()
    } else {
        format!(
            "<sevensinscode_shared_context>\n{full_ctx}\n</sevensinscode_shared_context>\n\n{latest_user_text}"
        )
    };
    let compact_prompt = if handoff_ctx.trim().is_empty() {
        latest_user_text.to_string()
    } else {
        format!(
            "<sevensinscode_shared_context>\n{}\n</sevensinscode_shared_context>\n\n{latest_user_text}",
            handoff_ctx.trim()
        )
    };

    ExternalPromptBundle {
        full_prompt,
        compact_prompt,
        context_hash,
    }
}

fn has_git_root(cwd: &Path) -> bool {
    let mut cur = Some(cwd);
    while let Some(dir) = cur {
        if dir.join(".git").exists() {
            return true;
        }
        cur = dir.parent();
    }
    false
}

/// Snapshots currently modified git-tracked files before an external turn (`agy` / `opencode`)
/// so any edits made by the external agent can be recorded into SevensinsCode's Undo checkpoints.
fn snapshot_workspace_files(cwd: &Path) -> HashMap<String, Option<Vec<u8>>> {
    let mut snap = HashMap::new();
    if !cwd.is_dir() || !has_git_root(cwd) {
        return snap;
    }
    let out = std::process::Command::new("git")
        .args(["status", "--porcelain"])
        .current_dir(cwd)
        .output();
    let Ok(out) = out else {
        return snap;
    };
    if !out.status.success() {
        return snap;
    }
    for line in String::from_utf8_lossy(&out.stdout).lines().take(64) {
        if line.len() < 4 {
            continue;
        }
        let rel = line[3..].trim().trim_matches('"');
        if rel.is_empty() || rel.contains(" -> ") {
            continue;
        }
        let full = cwd.join(rel);
        if full.is_file() {
            if let Ok(meta) = fs::metadata(&full) {
                if meta.len() <= 2 * 1024 * 1024 {
                    snap.insert(rel.to_string(), fs::read(&full).ok());
                }
            }
        } else {
            snap.insert(rel.to_string(), None);
        }
    }
    snap
}

fn spawn_external_checkpoints(
    db: Arc<EngineDb>,
    sid: String,
    assistant_id: String,
    cwd: PathBuf,
    before_snap: HashMap<String, Option<Vec<u8>>>,
) {
    if !cwd.is_dir() || !has_git_root(&cwd) {
        return;
    }
    tokio::task::spawn_blocking(move || {
        record_external_checkpoints(&db, &sid, &assistant_id, &cwd, &before_snap);
    });
}

fn record_external_checkpoints(
    db: &Arc<EngineDb>,
    sid: &str,
    assistant_id: &str,
    cwd: &Path,
    before_snap: &HashMap<String, Option<Vec<u8>>>,
) {
    if !cwd.is_dir() {
        return;
    }
    let out = std::process::Command::new("git")
        .args(["status", "--porcelain"])
        .current_dir(cwd)
        .output();
    let Ok(out) = out else {
        return;
    };
    if !out.status.success() {
        return;
    }

    for line in String::from_utf8_lossy(&out.stdout).lines().take(32) {
        if line.len() < 4 {
            continue;
        }
        let status = &line[..2];
        let rel = line[3..].trim().trim_matches('"');
        if rel.is_empty() || rel.contains(" -> ") {
            continue;
        }
        let full = cwd.join(rel);
        let after_bytes = if full.is_file() {
            fs::metadata(&full)
                .ok()
                .filter(|m| m.len() <= 2 * 1024 * 1024)
                .and_then(|_| fs::read(&full).ok())
        } else {
            None
        };

        let before_bytes: Option<Vec<u8>> = if let Some(prev) = before_snap.get(rel) {
            if prev.as_deref() == after_bytes.as_deref() {
                continue;
            }
            prev.clone()
        } else if status == "??" {
            None
        } else {
            // File was clean at HEAD before this turn — read HEAD version for Undo restore!
            std::process::Command::new("git")
                .args(["show", &format!("HEAD:{rel}")])
                .current_dir(cwd)
                .output()
                .ok()
                .filter(|o| o.status.success() && o.stdout.len() <= 2 * 1024 * 1024)
                .map(|o| o.stdout)
        };

        if before_bytes.as_deref() == after_bytes.as_deref() {
            continue;
        }
        let before_lines = before_bytes
            .as_deref()
            .map(|b| String::from_utf8_lossy(b).lines().count() as u32)
            .unwrap_or(0);
        let after_lines = after_bytes
            .as_deref()
            .map(|b| String::from_utf8_lossy(b).lines().count() as u32)
            .unwrap_or(0);
        let added = after_lines.saturating_sub(before_lines).max(if after_bytes.is_some() { 1 } else { 0 });
        let deleted = before_lines.saturating_sub(after_lines);
        let _ = db.record_checkpoint(
            sid,
            assistant_id,
            "external_edit",
            &full.to_string_lossy(),
            before_bytes.as_deref(),
            after_bytes.as_deref(),
            added,
            deleted,
        );
    }
}

async fn finalize_turn_skill_proposals(
    paths: &DaemonPaths,
    sid: &str,
    run: &Arc<SessionRun>,
    assistant_id: &str,
    events: &broadcast::Sender<Value>,
) {
    let mut created_any = false;
    {
        let mut live = run.live_messages.lock().await;
        if let Some(m) = live.iter_mut().find(|m| m.id == assistant_id) {
            if m.text.contains("<skill_proposal") {
                let (clean, proposals) =
                    crate::profiles::extract_skill_proposals_from_text(paths, sid, &m.text);
                m.text = clean;
                if !proposals.is_empty() {
                    created_any = true;
                }
            }
        }
    }
    let pending = crate::profiles::load_pending_skills(paths);
    if created_any || !pending.is_empty() {
        let _ = events.send(json!({
            "type": "pending_skills_update",
            "pending_skills": pending
        }));
    }
}

#[cfg(test)]
mod permission_tests {
    use super::*;

    #[test]
    fn always_allow_never_overrides_confirm_all() {
        assert!(should_ask_permission(PermissionMode::ConfirmAll, true, ToolRisk::Shell));
        assert!(!should_ask_permission(PermissionMode::ConfirmRisky, true, ToolRisk::Shell));
        assert!(should_ask_permission(PermissionMode::FullAuto, true, ToolRisk::Destructive));
        assert!(!should_ask_permission(PermissionMode::FullAccess, false, ToolRisk::Destructive));
    }
}
