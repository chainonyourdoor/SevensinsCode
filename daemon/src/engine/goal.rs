//! Autonomous `/goal` engine: multi-turn goal runner with independent shell or
//! LLM verification, budget limits (turns / tokens / minutes), Keep Improving
//! pass, and automatic quota-wait sleep & resume.

use crate::config::DaemonPaths;
use crate::engine::db::{EngineDb, GoalRecord};
use crate::engine::llm::router::stream_with_resilience;
use crate::engine::llm::{LlmContentPart, LlmMessage, LlmRequest, ThinkingLevel};
use crate::providers::load_effective_providers;
use reqwest::Client;
use serde::{Deserialize, Serialize};
use std::path::Path;
use std::process::Stdio;
use std::sync::Arc;
use std::time::Duration;
use tokio::process::Command;
use tokio::sync::watch;

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct GoalStartSpec {
    pub objective: String,
    #[serde(default)]
    pub verify_command: String,
    #[serde(default = "default_max_turns")]
    pub max_turns: u32,
    #[serde(default)]
    pub max_tokens: u64,
    #[serde(default)]
    pub max_minutes: u32,
    #[serde(default)]
    pub keep_improving: bool,
}

fn default_max_turns() -> u32 {
    10
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct GoalSummary {
    pub id: String,
    pub objective: String,
    pub verify_command: String,
    pub status: String,
    pub turns_used: u32,
    pub max_turns: u32,
    pub tokens_used: u64,
    pub max_tokens: u64,
    pub max_minutes: u32,
    pub keep_improving: bool,
    pub wait_until_ms: Option<i64>,
    pub last_check_output: String,
}

impl From<&GoalRecord> for GoalSummary {
    fn from(g: &GoalRecord) -> Self {
        Self {
            id: g.id.clone(),
            objective: g.objective.clone(),
            verify_command: g.verify_command.clone(),
            status: g.status.clone(),
            turns_used: g.turns_used,
            max_turns: g.max_turns,
            tokens_used: g.tokens_used,
            max_tokens: g.max_tokens,
            max_minutes: g.max_minutes,
            keep_improving: g.keep_improving,
            wait_until_ms: g.wait_until_ms,
            last_check_output: g.last_check_output.clone(),
        }
    }
}

/// Parse `/goal <objective> [--check "cmd"] [--turns N] [--minutes M] [--tokens K] [--keep-improving]`.
pub fn parse_goal_slash_spec(raw: &str) -> Result<GoalStartSpec, String> {
    let tokens = shell_split(raw);
    let mut objective_parts = Vec::new();
    let mut verify_command = String::new();
    let mut max_turns = 10u32;
    let mut max_tokens = 0u64;
    let mut max_minutes = 0u32;
    let mut keep_improving = false;

    let mut i = 0usize;
    while i < tokens.len() {
        match tokens[i].as_str() {
            "--check" | "-c" => {
                i += 1;
                if i < tokens.len() {
                    verify_command = tokens[i].clone();
                }
            }
            "--turns" | "-t" => {
                i += 1;
                if let Some(n) = tokens.get(i).and_then(|s| s.parse::<u32>().ok()) {
                    max_turns = n.clamp(1, 50);
                }
            }
            "--minutes" | "--budget-min" => {
                i += 1;
                if let Some(m) = tokens.get(i).and_then(|s| s.parse::<u32>().ok()) {
                    max_minutes = m.min(720);
                }
            }
            "--tokens" => {
                i += 1;
                if let Some(s) = tokens.get(i) {
                    let clean = s.trim().to_ascii_lowercase();
                    max_tokens = if let Some(k) = clean.strip_suffix('k') {
                        k.parse::<u64>().unwrap_or(0).saturating_mul(1000)
                    } else {
                        clean.parse::<u64>().unwrap_or(0)
                    };
                }
            }
            "--keep-improving" => {
                keep_improving = true;
            }
            other => objective_parts.push(other.to_string()),
        }
        i += 1;
    }

    let objective = objective_parts.join(" ").trim().to_string();
    if objective.is_empty() {
        return Err(
            "Usage: /goal <objective> [--check \"cargo test\"] [--turns 10] [--minutes 30] [--keep-improving]"
                .to_string(),
        );
    }

    Ok(GoalStartSpec {
        objective,
        verify_command,
        max_turns,
        max_tokens,
        max_minutes,
        keep_improving,
    })
}

fn shell_split(input: &str) -> Vec<String> {
    let mut out = Vec::new();
    let mut cur = String::new();
    let mut quote: Option<char> = None;
    let mut chars = input.chars().peekable();
    while let Some(c) = chars.next() {
        match quote {
            Some(q) if c == q => quote = None,
            Some(_) if c == '\\' => {
                if let Some(next) = chars.next() {
                    cur.push(next);
                }
            }
            Some(_) => cur.push(c),
            None if c == '"' || c == '\'' => quote = Some(c),
            None if c.is_whitespace() => {
                if !cur.is_empty() {
                    out.push(std::mem::take(&mut cur));
                }
            }
            None => cur.push(c),
        }
    }
    if !cur.is_empty() {
        out.push(cur);
    }
    out
}

/// Compute quota wait duration in seconds (5m, 10m, 20m, 40m, 60m; stops after 24h cumulative).
pub fn quota_wait_delay_secs(attempt: u32) -> Option<u64> {
    const SCHEDULE: &[u64] = &[5 * 60, 10 * 60, 20 * 60, 40 * 60, 60 * 60];
    if attempt >= 24 {
        return None;
    }
    let idx = (attempt as usize).min(SCHEDULE.len() - 1);
    Some(SCHEDULE[idx])
}

pub fn is_waitable_quota_error(err_msg: &str) -> bool {
    let lower = err_msg.to_ascii_lowercase();
    let is_limit = lower.contains("429")
        || lower.contains("rate limit")
        || lower.contains("too many requests")
        || lower.contains("quota")
        || lower.contains("overloaded")
        || lower.contains("529");
    let is_permanent = lower.contains("invalid api key")
        || lower.contains("incorrect api key")
        || lower.contains("unauthorized")
        || lower.contains("context length")
        || lower.contains("cancelled");
    is_limit && !is_permanent
}

pub fn check_goal_budget(goal: &GoalRecord, now_ms: i64) -> Option<String> {
    if goal.turns_used >= goal.max_turns {
        return Some(format!("Turn limit reached ({}/{})", goal.turns_used, goal.max_turns));
    }
    if goal.max_tokens > 0 && goal.tokens_used >= goal.max_tokens {
        return Some(format!(
            "Token budget reached ({}/{})",
            goal.tokens_used, goal.max_tokens
        ));
    }
    if goal.max_minutes > 0 {
        let elapsed_min = ((now_ms - goal.started_at).max(0) as u64) / 60_000;
        if elapsed_min >= goal.max_minutes as u64 {
            return Some(format!(
                "Time budget reached ({elapsed_min}/{} min)",
                goal.max_minutes
            ));
        }
    }
    None
}

/// Independent shell check command for a goal.
pub async fn run_goal_shell_check(
    cwd: &Path,
    command: &str,
    mut cancel_rx: watch::Receiver<bool>,
) -> Result<(bool, String), String> {
    let mut cmd = Command::new("bash");
    cmd.args(["-lc", command])
        .current_dir(cwd)
        .env("NO_COLOR", "1")
        .stdin(Stdio::null())
        .stdout(Stdio::piped())
        .stderr(Stdio::piped())
        .kill_on_drop(true);

    #[cfg(unix)]
    unsafe {
        cmd.pre_exec(|| {
            libc::setsid();
            Ok(())
        });
    }

    let child = cmd
        .spawn()
        .map_err(|e| format!("Failed spawning goal check: {e}"))?;
    let pid = child.id().map(|p| p as i32);

    let out = tokio::select! {
        biased;
        _ = async {
            while !*cancel_rx.borrow() {
                if cancel_rx.changed().await.is_err() {
                    std::future::pending::<()>().await;
                }
            }
        } => {
            #[cfg(unix)]
            if let Some(p) = pid.filter(|&p| p > 1) {
                unsafe { libc::kill(-p, libc::SIGKILL); }
            }
            return Err("Cancelled".to_string());
        }
        res = tokio::time::timeout(Duration::from_secs(180), child.wait_with_output()) => {
            match res {
                Ok(Ok(o)) => o,
                Ok(Err(e)) => return Err(format!("Goal check error: {e}")),
                Err(_) => {
                    #[cfg(unix)]
                    if let Some(p) = pid.filter(|&p| p > 1) {
                        unsafe { libc::kill(-p, libc::SIGKILL); }
                    }
                    return Ok((false, "Goal verification command timed out after 180s.".to_string()));
                }
            }
        }
    };

    let stdout = String::from_utf8_lossy(&out.stdout);
    let stderr = String::from_utf8_lossy(&out.stderr);
    let mut combined = String::new();
    if !stdout.trim().is_empty() {
        combined.push_str(stdout.trim());
    }
    if !stderr.trim().is_empty() {
        if !combined.is_empty() {
            combined.push_str("\n--- stderr ---\n");
        }
        combined.push_str(stderr.trim());
    }
    if combined.len() > 4000 {
        let start = combined.len() - 4000;
        let mut boundary = start;
        while boundary < combined.len() && !combined.is_char_boundary(boundary) {
            boundary += 1;
        }
        combined = format!("...[truncated]\n{}", &combined[boundary..]);
    }
    let code = out.status.code().unwrap_or(-1);
    Ok((out.status.success(), format!("Exit {code}:\n{combined}")))
}

/// Independent LLM verifier check when no shell `--check` command was supplied.
pub async fn run_goal_llm_verifier(
    paths: &DaemonPaths,
    http: &Client,
    model_ref: &str,
    objective: &str,
    last_assistant_text: &str,
    cancel_rx: watch::Receiver<bool>,
) -> Result<(bool, String), String> {
    let store = load_effective_providers(paths);
    let req = LlmRequest {
        model: model_ref.to_string(),
        system_prompt: "You are an independent strict goal verifier. Decide if the objective has been genuinely completed based on the agent's last response and evidence. Reply starting with either 'VERIFIED:' (only if completely satisfied with concrete evidence) or 'INCOMPLETE:' followed by the exact missing items."
            .to_string(),
        messages: vec![LlmMessage::User {
            parts: vec![LlmContentPart::Text(format!(
                "Objective:\n{objective}\n\nLatest agent output:\n{}",
                last_assistant_text.chars().take(6000).collect::<String>()
            ))],
        }],
        tools: Vec::new(),
        thinking: ThinkingLevel::Low,
        max_tokens: 512,
    };
    let out = stream_with_resilience(
        http,
        &store,
        model_ref,
        &req,
        Duration::from_secs(60),
        cancel_rx,
        |_| {},
    )
    .await
    .map_err(|e| e.message())?;
    let trimmed = out.text.trim().to_string();
    let passed = trimmed.to_ascii_uppercase().starts_with("VERIFIED");
    Ok((passed, trimmed))
}

pub fn build_goal_turn_prompt(goal: &GoalRecord, prev_feedback: Option<&str>) -> String {
    let mut s = format!(
        "[AUTONOMOUS GOAL — Turn {}/{}]\nObjective: {}\n",
        goal.turns_used + 1,
        goal.max_turns,
        goal.objective
    );
    if !goal.verify_command.is_empty() {
        s.push_str(&format!(
            "Verification check command: `{}` (must exit 0 before completion)\n",
            goal.verify_command
        ));
    }
    if let Some(fb) = prev_feedback.filter(|f| !f.trim().is_empty()) {
        s.push_str(&format!("\nPrevious verification feedback:\n{}\n", fb.trim()));
    }
    if goal.keep_improving && goal.turns_used > 0 {
        s.push_str("\nKeep Improving mode is enabled: verify everything still passes, then inspect for any remaining edge cases, bugs, or cleanups before finishing.\n");
    } else {
        s.push_str("\nWork autonomously using tools until the objective is complete and verified.");
    }
    s
}

pub fn save_goal_status(
    db: &Arc<EngineDb>,
    goal: &mut GoalRecord,
    status: &str,
    wait_until_ms: Option<i64>,
    check_output: Option<String>,
) {
    goal.status = status.to_string();
    goal.wait_until_ms = wait_until_ms;
    if let Some(out) = check_output {
        goal.last_check_output = out;
    }
    goal.updated_at = chrono::Utc::now().timestamp_millis();
    let _ = db.upsert_goal(goal);
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn parses_goal_slash_flags_and_quoted_check_command() {
        let spec = parse_goal_slash_spec(
            r#"Fix all auth tests --check "cargo test auth" --turns 12 --minutes 45 --tokens 200k --keep-improving"#,
        )
        .unwrap();
        assert_eq!(spec.objective, "Fix all auth tests");
        assert_eq!(spec.verify_command, "cargo test auth");
        assert_eq!(spec.max_turns, 12);
        assert_eq!(spec.max_minutes, 45);
        assert_eq!(spec.max_tokens, 200_000);
        assert!(spec.keep_improving);
    }

    #[test]
    fn quota_wait_schedule_backs_off_and_caps() {
        assert_eq!(quota_wait_delay_secs(0), Some(300));
        assert_eq!(quota_wait_delay_secs(1), Some(600));
        assert_eq!(quota_wait_delay_secs(4), Some(3600));
        assert_eq!(quota_wait_delay_secs(24), None);
        assert!(is_waitable_quota_error("HTTP 429: rate limit exceeded"));
        assert!(!is_waitable_quota_error("HTTP 401: invalid API key"));
    }
}
