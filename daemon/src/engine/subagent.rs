//! Parallel subagent executor for Sevensins Native Engine.
//!
//! Spawns focused child agents that inherit parent tools (read-only in Plan mode
//! or when `read_only=true`; full tools with serialized approval queue in Code
//! mode), run concurrently in batches, share the parent cancellation signal, and
//! record token usage to SQLite.

use crate::config::DaemonPaths;
use crate::engine::db::{EngineDb, UsageEntry};
use crate::engine::llm::router::stream_with_resilience;
use crate::engine::llm::{
    LlmContentPart, LlmError, LlmMessage, LlmRequest, LlmToolDef, ThinkingLevel,
};
use crate::engine::runner::{
    request_tool_approval_raw, should_ask_permission, ApprovalOutcome, PermissionMode, SessionRun,
};
use crate::engine::tools::{
    all_tool_defs, execute_tool, is_read_only_tool, tool_display_title, tool_risk, ToolContext,
    ToolExecResult,
};
use crate::providers::{collect_all_secret_keys, load_effective_providers};
use reqwest::Client;
use serde_json::{json, Value};
use std::path::PathBuf;
use std::sync::{Arc, Mutex as StdMutex};
use std::time::Duration;
use tokio::sync::{broadcast, watch, Mutex};

const MAX_SUBAGENT_STEPS: usize = 16;

pub fn subagent_tool_def() -> LlmToolDef {
    LlmToolDef {
        name: "spawn_subagent".into(),
        description: "Spawn a focused child agent to research, audit, or edit an independent slice of work in parallel. Multiple spawn_subagent calls in one turn execute concurrently. Set read_only=true for fast exploration.".into(),
        parameters: json!({
            "type": "object",
            "properties": {
                "role": { "type": "string", "description": "Short 2-4 word role title (e.g. 'Codebase Researcher', 'Test Fixer')" },
                "prompt": { "type": "string", "description": "Self-contained task instructions and what to report back" },
                "read_only": { "type": "boolean", "description": "Default true. When false (Code mode only), subagent can edit files & run shell under serialized approvals." },
                "model": { "type": "string", "description": "Optional provider/model override (overridden if session subagent_model is pinned)" }
            },
            "required": ["role", "prompt"]
        }),
    }
}

pub struct SubagentParentCtx {
    pub session_id: String,
    pub message_id: String,
    pub tool_call_id: String,
    pub cwd: PathBuf,
    pub paths: DaemonPaths,
    pub db: Arc<EngineDb>,
    pub http: Client,
    pub events: broadcast::Sender<Value>,
    pub active_session_id: Arc<Mutex<Option<String>>>,
    pub run: Arc<SessionRun>,
    pub auto_approve: Arc<StdMutex<bool>>,
    pub permission_mode: PermissionMode,
    pub parent_plan_mode: bool,
    pub default_model_ref: String,
    pub pinned_subagent_model_ref: String,
    pub thinking: ThinkingLevel,
    pub cancel_rx: watch::Receiver<bool>,
}

pub async fn run_subagent_tool(args: &Value, parent: SubagentParentCtx) -> ToolExecResult {
    let role = args
        .get("role")
        .and_then(Value::as_str)
        .unwrap_or("Subagent")
        .trim()
        .to_string();
    let prompt = match args.get("prompt").and_then(Value::as_str) {
        Some(p) if !p.trim().is_empty() => p.trim().to_string(),
        _ => return ToolExecResult::err("subagent", format!("Subagent: {role}"), "prompt is required"),
    };
    let req_read_only = args
        .get("read_only")
        .and_then(Value::as_bool)
        .unwrap_or(true);
    let effective_read_only = parent.parent_plan_mode || req_read_only;

    // Session-pinned subagent model takes precedence over per-call override, else main model
    let chosen_model = if !parent.pinned_subagent_model_ref.trim().is_empty() {
        parent.pinned_subagent_model_ref.clone()
    } else if let Some(ov) = args
        .get("model")
        .and_then(Value::as_str)
        .map(str::trim)
        .filter(|s| !s.is_empty())
    {
        ov.to_string()
    } else {
        parent.default_model_ref.clone()
    };

    let mode_tag = if effective_read_only { "read-only" } else { "act" };
    let title = format!("Subagent [{role}] ({mode_tag})");

    // Exclude ask_user and spawn_subagent from child tools (depth-1 cap, no interactive blocks)
    let child_tools: Vec<LlmToolDef> = all_tool_defs(effective_read_only)
        .into_iter()
        .filter(|t| t.name != "ask_user" && t.name != "spawn_subagent")
        .collect();

    let system_prompt = format!(
        "You are a focused Sevensins subagent acting as '{role}'.\n\
         Workspace: {}\n\
         Access: {}\n\
         Complete the assigned slice thoroughly using the available tools, then return a concise, verified report of findings or changes (citing exact file paths and commands run).",
        parent.cwd.display(),
        if effective_read_only {
            "READ-ONLY (do not attempt edits)"
        } else {
            "CODE ACT (full workspace tools)"
        }
    );

    let mut history = vec![LlmMessage::User {
        parts: vec![LlmContentPart::Text(prompt)],
    }];

    let mut final_text = String::new();
    let mut steps_ran = 0usize;
    let mut total_in = 0u64;
    let mut total_out = 0u64;
    let mut step_log: Vec<String> = Vec::new();

    for step in 0..MAX_SUBAGENT_STEPS {
        if *parent.cancel_rx.borrow() {
            return ToolExecResult::err("subagent", title, "Subagent cancelled with parent turn.");
        }
        steps_ran = step + 1;
        emit_subagent_progress(&parent, &title, &format!("Step {steps_ran}/{MAX_SUBAGENT_STEPS}…")).await;

        let store = load_effective_providers(&parent.paths);
        let secrets = collect_all_secret_keys(&store);
        let req = LlmRequest {
            model: chosen_model.clone(),
            system_prompt: system_prompt.clone(),
            messages: history.clone(),
            tools: child_tools.clone(),
            thinking: parent.thinking,
            max_tokens: 8_192,
        };

        let outcome = match stream_with_resilience(
            &parent.http,
            &store,
            &chosen_model,
            &req,
            Duration::from_secs(120),
            parent.cancel_rx.clone(),
            |_| {},
        )
        .await
        {
            Ok(o) => o,
            Err(LlmError::Cancelled) => {
                return ToolExecResult::err("subagent", title, "Subagent cancelled.");
            }
            Err(e) => {
                return ToolExecResult::err(
                    "subagent",
                    title,
                    format!("Subagent failed on step {steps_ran}: {}", e.message()),
                );
            }
        };

        total_in = total_in.saturating_add(outcome.usage.input_tokens);
        total_out = total_out.saturating_add(outcome.usage.output_tokens);
        let _ = parent.db.record_usage(&UsageEntry {
            session_id: parent.session_id.clone(),
            provider_id: outcome.provider_id.clone(),
            model_id: outcome.model_id.clone(),
            input_tokens: outcome.usage.input_tokens,
            output_tokens: outcome.usage.output_tokens,
            cache_read_tokens: outcome.usage.cache_read_tokens,
            duration_ms: outcome.duration_ms,
            first_token_ms: outcome.first_token_ms,
            status: "subagent".to_string(),
            created_at: chrono::Utc::now().timestamp_millis(),
        });

        history.push(LlmMessage::Assistant {
            text: outcome.text.clone(),
            thought: outcome.thought.clone(),
            tool_calls: outcome.tool_calls.clone(),
        });

        if !outcome.text.trim().is_empty() {
            final_text = outcome.text.clone();
        }

        if outcome.tool_calls.is_empty() {
            break;
        }

        for tc in &outcome.tool_calls {
            if *parent.cancel_rx.borrow() {
                return ToolExecResult::err("subagent", title, "Subagent cancelled.");
            }
            let call_title = tool_display_title(&tc.name, &tc.arguments);
            let is_ro = is_read_only_tool(&tc.name, &tc.arguments);

            if effective_read_only && !is_ro {
                history.push(LlmMessage::ToolResult {
                    tool_call_id: tc.id.clone(),
                    tool_name: tc.name.clone(),
                    content: "Blocked: subagent is running in read-only mode.".to_string(),
                    is_error: true,
                });
                continue;
            }

            emit_subagent_progress(
                &parent,
                &title,
                &format!("Step {steps_ran}: {call_title}"),
            )
            .await;

            // Serialize mutating/shell approvals & execution across concurrent subagents
            let _write_guard = if !is_ro {
                Some(parent.run.subagent_action_lock.lock().await)
            } else {
                None
            };

            let risk = tool_risk(&tc.name, &tc.arguments);
            let auto_approve = *parent
                .auto_approve
                .lock()
                .unwrap_or_else(|e| e.into_inner());
            if should_ask_permission(parent.permission_mode, auto_approve, risk) {
                let raw_in = serde_json::to_string_pretty(&tc.arguments).unwrap_or_default();
                let approval_title = format!("[Subagent: {role}] {call_title}");
                match request_tool_approval_raw(
                    &parent.run,
                    &parent.events,
                    &parent.cancel_rx,
                    &parent.session_id,
                    &approval_title,
                    &tc.name,
                    &raw_in,
                )
                .await
                {
                    ApprovalOutcome::AllowOnce => {}
                    ApprovalOutcome::AllowAlways => {
                        if let Ok(mut aa) = parent.auto_approve.lock() {
                            *aa = true;
                        }
                    }
                    ApprovalOutcome::Deny => {
                        history.push(LlmMessage::ToolResult {
                            tool_call_id: tc.id.clone(),
                            tool_name: tc.name.clone(),
                            content: "User denied permission for subagent action.".to_string(),
                            is_error: true,
                        });
                        continue;
                    }
                    ApprovalOutcome::Cancelled => {
                        return ToolExecResult::err("subagent", title, "Subagent cancelled.");
                    }
                }
            }

            let ctx = ToolContext {
                session_id: parent.session_id.clone(),
                message_id: parent.message_id.clone(),
                tool_call_id: tc.id.clone(),
                cwd: parent.cwd.clone(),
                db: Arc::clone(&parent.db),
                paths: parent.paths.clone(),
                secrets: secrets.clone(),
                full_access: parent.permission_mode == PermissionMode::FullAccess,
                cancel_rx: parent.cancel_rx.clone(),
                tool_outputs: Arc::clone(&parent.run.tool_outputs),
                verifications: Arc::clone(&parent.run.verifications),
            };
            let res = execute_tool(&tc.name, &tc.arguments, &ctx).await;
            step_log.push(format!(
                "- {} ({})",
                call_title,
                if res.ok { "ok" } else { "failed" }
            ));
            history.push(LlmMessage::ToolResult {
                tool_call_id: tc.id.clone(),
                tool_name: tc.name.clone(),
                content: res.output,
                is_error: !res.ok,
            });
        }
    }

    let report = if final_text.trim().is_empty() {
        format!(
            "Subagent [{role}] finished in {steps_ran} step(s) (tokens: {total_in} in / {total_out} out).\nActions:\n{}",
            step_log.join("\n")
        )
    } else {
        format!(
            "{}\n\n[Subagent '{role}' · {steps_ran} step(s) · {} tool calls · {total_in} in / {total_out} out]",
            final_text.trim(),
            step_log.len()
        )
    };

    ToolExecResult::ok(
        "subagent",
        format!("Subagent [{role}] ({steps_ran} steps)"),
        report,
    )
}

async fn emit_subagent_progress(parent: &SubagentParentCtx, title: &str, detail: &str) {
    if parent.active_session_id.lock().await.as_deref() != Some(parent.session_id.as_str()) {
        return;
    }
    let _ = parent.events.send(json!({
        "type": "update",
        "update": {
            "sessionUpdate": "tool_call_update",
            "toolCallId": parent.tool_call_id,
            "title": format!("{title} · {detail}"),
            "status": "in_progress",
            "kind": "subagent"
        }
    }));
}
