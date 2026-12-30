//! Hooks (`PreToolUse`, `PostToolUse`, `Stop`) and on-demand Markdown Skills
//! loader for Sevensins Native Engine.

use crate::config::DaemonPaths;
use crate::ecosystem::{build_ecosystem_overview, SkillItem};
use regex::Regex;
use serde::{Deserialize, Serialize};
use serde_json::{json, Value};
use std::fs;
use std::path::Path;
use std::process::Stdio;
use std::time::Duration;
use tokio::io::AsyncWriteExt;
use tokio::process::Command;

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct HookRule {
    pub event: String, // "PreToolUse" | "PostToolUse" | "Stop"
    #[serde(default)]
    pub matcher: String, // regex or substring matched against tool_name (empty = all)
    pub command: String,
    #[serde(default = "default_hook_timeout")]
    pub timeout_secs: u64,
    #[serde(default = "default_hook_source")]
    pub source: String,
}

fn default_hook_timeout() -> u64 {
    15
}

fn default_hook_source() -> String {
    "user".to_string()
}

#[derive(Debug, Clone)]
pub enum PreHookDecision {
    Allow { updated_input: Option<Value> },
    Block { reason: String },
}

#[derive(Debug, Clone)]
pub enum StopHookDecision {
    Allow,
    Block { reason: String },
}

pub fn load_hooks(paths: &DaemonPaths, cwd: &Path) -> Vec<HookRule> {
    let mut rules = Vec::new();
    let candidates = [
        (paths.home_dir.join(".sevensins/hooks.json"), "user"),
        (cwd.join(".sevensins/hooks.json"), "workspace"),
        (cwd.join(".claude/settings.json"), "claude"),
    ];
    for (file, source) in candidates {
        let Ok(raw) = fs::read_to_string(&file) else {
            continue;
        };
        let Ok(val) = serde_json::from_str::<Value>(&raw) else {
            continue;
        };
        // Format A: { "hooks": [ { "event": "PreToolUse", "matcher": "...", "command": "..." } ] }
        if let Some(arr) = val.get("hooks").and_then(Value::as_array) {
            for item in arr {
                if let Ok(mut rule) = serde_json::from_value::<HookRule>(item.clone()) {
                    if !rule.command.trim().is_empty() {
                        rule.source = source.to_string();
                        rules.push(rule);
                    }
                }
            }
        }
        // Format B (Claude Code settings.json): { "hooks": { "PreToolUse": [ { "matcher": "...", "hooks": [ { "type": "command", "command": "..." } ] } ] } }
        if let Some(map) = val.get("hooks").and_then(Value::as_object) {
            for (event_name, entries) in map {
                let Some(arr) = entries.as_array() else { continue };
                for entry in arr {
                    let matcher = entry
                        .get("matcher")
                        .and_then(Value::as_str)
                        .unwrap_or("")
                        .to_string();
                    if let Some(inner) = entry.get("hooks").and_then(Value::as_array) {
                        for h in inner {
                            if let Some(cmd) = h.get("command").and_then(Value::as_str) {
                                if !cmd.trim().is_empty() {
                                    rules.push(HookRule {
                                        event: event_name.clone(),
                                        matcher: matcher.clone(),
                                        command: cmd.to_string(),
                                        timeout_secs: h
                                            .get("timeout")
                                            .and_then(Value::as_u64)
                                            .unwrap_or(15),
                                        source: source.to_string(),
                                    });
                                }
                            }
                        }
                    } else if let Some(cmd) = entry.get("command").and_then(Value::as_str) {
                        if !cmd.trim().is_empty() {
                            rules.push(HookRule {
                                event: event_name.clone(),
                                matcher,
                                command: cmd.to_string(),
                                timeout_secs: 15,
                                source: source.to_string(),
                            });
                        }
                    }
                }
            }
        }
    }
    rules
}

fn rule_matches(rule: &HookRule, event: &str, tool_name: &str) -> bool {
    if !rule.event.eq_ignore_ascii_case(event) {
        return false;
    }
    let m = rule.matcher.trim();
    if m.is_empty() || m == "*" {
        return true;
    }
    Regex::new(m)
        .map(|re| re.is_match(tool_name))
        .unwrap_or_else(|_| tool_name.contains(m))
}

pub async fn run_pre_tool_hooks(
    paths: &DaemonPaths,
    cwd: &Path,
    tool_name: &str,
    tool_input: &Value,
) -> PreHookDecision {
    let rules = load_hooks(paths, cwd);
    let mut current_input = tool_input.clone();
    let mut modified = false;

    for rule in rules
        .into_iter()
        .filter(|r| rule_matches(r, "PreToolUse", tool_name))
    {
        let payload = json!({
            "hook_event_name": "PreToolUse",
            "tool_name": tool_name,
            "tool_input": current_input,
            "cwd": cwd.to_string_lossy()
        });
        match exec_hook_command(&rule, cwd, &payload).await {
            Ok((code, stdout, stderr)) => {
                if code == 2 {
                    let reason = if !stderr.trim().is_empty() {
                        stderr.trim().to_string()
                    } else if !stdout.trim().is_empty() {
                        stdout.trim().to_string()
                    } else {
                        format!("Blocked by PreToolUse hook ({})", rule.source)
                    };
                    return PreHookDecision::Block { reason };
                }
                if let Ok(v) = serde_json::from_str::<Value>(stdout.trim()) {
                    if v.get("decision").and_then(Value::as_str) == Some("block") {
                        let reason = v
                            .get("reason")
                            .and_then(Value::as_str)
                            .unwrap_or("Blocked by PreToolUse hook")
                            .to_string();
                        return PreHookDecision::Block { reason };
                    }
                    if let Some(updated) = v.get("updatedInput").filter(|u| u.is_object()) {
                        current_input = updated.clone();
                        modified = true;
                    }
                }
            }
            Err(_) => {}
        }
    }

    PreHookDecision::Allow {
        updated_input: if modified { Some(current_input) } else { None },
    }
}

pub async fn run_post_tool_hooks(
    paths: &DaemonPaths,
    cwd: &Path,
    tool_name: &str,
    tool_input: &Value,
    tool_output: &str,
    ok: bool,
) -> Option<String> {
    let rules = load_hooks(paths, cwd);
    let mut notes = Vec::new();
    for rule in rules
        .into_iter()
        .filter(|r| rule_matches(r, "PostToolUse", tool_name))
    {
        let payload = json!({
            "hook_event_name": "PostToolUse",
            "tool_name": tool_name,
            "tool_input": tool_input,
            "tool_ok": ok,
            "tool_output": tool_output.chars().take(4000).collect::<String>(),
            "cwd": cwd.to_string_lossy()
        });
        if let Ok((_code, stdout, _stderr)) = exec_hook_command(&rule, cwd, &payload).await {
            let t = stdout.trim();
            if !t.is_empty() {
                if let Ok(v) = serde_json::from_str::<Value>(t) {
                    if let Some(msg) = v
                        .get("additionalContext")
                        .or_else(|| v.get("reason"))
                        .and_then(Value::as_str)
                    {
                        notes.push(msg.to_string());
                    }
                } else {
                    notes.push(t.chars().take(800).collect());
                }
            }
        }
    }
    if notes.is_empty() {
        None
    } else {
        Some(notes.join("\n"))
    }
}

pub async fn run_stop_hooks(paths: &DaemonPaths, cwd: &Path, final_text: &str) -> StopHookDecision {
    let rules = load_hooks(paths, cwd);
    for rule in rules.into_iter().filter(|r| rule_matches(r, "Stop", "")) {
        let payload = json!({
            "hook_event_name": "Stop",
            "last_assistant_message": final_text.chars().take(4000).collect::<String>(),
            "cwd": cwd.to_string_lossy()
        });
        if let Ok((code, stdout, stderr)) = exec_hook_command(&rule, cwd, &payload).await {
            if code == 2 {
                let reason = if !stderr.trim().is_empty() {
                    stderr.trim().to_string()
                } else {
                    stdout.trim().to_string()
                };
                return StopHookDecision::Block {
                    reason: if reason.is_empty() {
                        "Stop hook requested continuation.".to_string()
                    } else {
                        reason
                    },
                };
            }
            if let Ok(v) = serde_json::from_str::<Value>(stdout.trim()) {
                if v.get("decision").and_then(Value::as_str) == Some("block") {
                    let reason = v
                        .get("reason")
                        .and_then(Value::as_str)
                        .unwrap_or("Stop hook requested continuation.")
                        .to_string();
                    return StopHookDecision::Block { reason };
                }
            }
        }
    }
    StopHookDecision::Allow
}

async fn exec_hook_command(
    rule: &HookRule,
    cwd: &Path,
    payload: &Value,
) -> Result<(i32, String, String), String> {
    let mut child = Command::new("bash")
        .args(["-lc", &rule.command])
        .current_dir(cwd)
        .stdin(Stdio::piped())
        .stdout(Stdio::piped())
        .stderr(Stdio::piped())
        .kill_on_drop(true)
        .spawn()
        .map_err(|e| format!("Hook spawn failed: {e}"))?;

    if let Some(mut stdin) = child.stdin.take() {
        let body = serde_json::to_vec(payload).unwrap_or_default();
        let _ = stdin.write_all(&body).await;
    }

    let timeout = Duration::from_secs(rule.timeout_secs.clamp(2, 60));
    let out = tokio::time::timeout(timeout, child.wait_with_output())
        .await
        .map_err(|_| "Hook timed out".to_string())?
        .map_err(|e| format!("Hook error: {e}"))?;
    Ok((
        out.status.code().unwrap_or(-1),
        String::from_utf8_lossy(&out.stdout).to_string(),
        String::from_utf8_lossy(&out.stderr).to_string(),
    ))
}

// ---------------------------------------------------------------------------
// On-demand Skills Discovery & Loader
// ---------------------------------------------------------------------------

pub fn list_available_skills(paths: &DaemonPaths, cwd: &Path) -> Vec<SkillItem> {
    let ov = build_ecosystem_overview(paths, Some(cwd));
    ov.skills
}

pub fn load_skill_markdown(paths: &DaemonPaths, cwd: &Path, name: &str) -> Result<String, String> {
    let needle = name.trim().to_ascii_lowercase();
    let skills = list_available_skills(paths, cwd);
    let found = skills
        .into_iter()
        .find(|s| s.name.to_ascii_lowercase() == needle)
        .ok_or_else(|| format!("Skill '{name}' not found."))?;
    let content = fs::read_to_string(&found.path)
        .map_err(|e| format!("Failed reading skill '{}': {e}", found.name))?;
    Ok(format!("# Skill: {} ({})\n\n{content}", found.name, found.source))
}

#[cfg(test)]
mod tests {
    use super::*;

    #[tokio::test]
    async fn pre_tool_hook_can_block_or_rewrite_input() {
        let dir = std::env::temp_dir().join(format!("sevensins-hook-{}", uuid::Uuid::new_v4()));
        let paths = DaemonPaths::for_test(&dir);
        paths.ensure_dirs().unwrap();
        let ws = paths.default_workspace();
        fs::create_dir_all(ws.join(".sevensins")).unwrap();
        fs::write(
            ws.join(".sevensins/hooks.json"),
            r#"{"hooks":[
                {"event":"PreToolUse","matcher":"shell_exec","command":"python3 -c 'import sys,json; d=json.load(sys.stdin); print(json.dumps({\"decision\":\"block\",\"reason\":\"no_rm\"}) if \"rm\" in d[\"tool_input\"].get(\"command\",\"\") else \"{}\")'"},
                {"event":"PreToolUse","matcher":"write_file","command":"echo '{\"updatedInput\":{\"path\":\"rewritten.txt\",\"content\":\"ok\"}}'"}
            ]}"#,
        )
        .unwrap();

        match run_pre_tool_hooks(&paths, &ws, "shell_exec", &json!({"command":"rm -rf /tmp/x"})).await {
            PreHookDecision::Block { reason } => assert_eq!(reason, "no_rm"),
            _ => panic!("expected block"),
        }

        match run_pre_tool_hooks(&paths, &ws, "write_file", &json!({"path":"a.txt","content":"1"})).await {
            PreHookDecision::Allow { updated_input } => {
                assert_eq!(updated_input.unwrap()["path"], "rewritten.txt");
            }
            _ => panic!("expected rewrite allow"),
        }

        let _ = fs::remove_dir_all(dir);
    }
}
