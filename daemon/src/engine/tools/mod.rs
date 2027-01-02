//! Native tool registry, permission classification, verification tracking,
//! and secret redaction for the Sevensins Native Agent Engine.

pub mod codegraph;
mod command_risk;
pub mod device_rpc;
pub mod fs;
pub mod git;
pub mod mcp;
pub mod shell;
pub mod web;

use crate::types::PlanEntry;
use crate::config::DaemonPaths;
use crate::engine::db::{EngineDb, StructuredMemory};
use crate::engine::llm::LlmToolDef;
use serde::{Deserialize, Serialize};
use serde_json::{json, Value};
use std::collections::HashMap;
use std::path::{Path, PathBuf};
use std::sync::{Arc, Mutex};
use tokio::sync::watch;

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum ToolRisk {
    ReadOnly,
    WorkspaceWrite,
    Shell,
    Destructive,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct VerificationRecord {
    pub command: String,
    pub passed: bool,
    pub exit_code: i32,
    pub stale: bool,
    pub recorded_at: i64,
}

pub struct ToolContext {
    pub session_id: String,
    pub message_id: String,
    pub tool_call_id: String,
    pub cwd: PathBuf,
    pub db: Arc<EngineDb>,
    pub paths: DaemonPaths,
    pub secrets: Vec<String>,
    pub full_access: bool,
    pub cancel_rx: watch::Receiver<bool>,
    pub tool_outputs: Arc<Mutex<HashMap<String, String>>>,
    pub verifications: Arc<Mutex<Vec<VerificationRecord>>>,
}

impl ToolContext {
    pub fn resolve_path(&self, raw: &str) -> Result<PathBuf, String> {
        let trimmed = raw.trim();
        if trimmed.is_empty() {
            return Err("Path cannot be empty".to_string());
        }
        let p = Path::new(trimmed);
        let joined = if p.is_absolute() {
            p.to_path_buf()
        } else {
            self.cwd.join(p)
        };
        Ok(normalize_lexical(&joined))
    }

    pub fn ensure_within_workspace(&self, target: &Path) -> Result<(), String> {
        if self.full_access {
            return Ok(());
        }
        let ws = std::fs::canonicalize(&self.cwd).unwrap_or_else(|_| normalize_lexical(&self.cwd));
        let resolved = if target.exists() {
            std::fs::canonicalize(target).unwrap_or_else(|_| normalize_lexical(target))
        } else if let Some(parent) = target.parent() {
            let cp = std::fs::canonicalize(parent).unwrap_or_else(|_| normalize_lexical(parent));
            if let Some(name) = target.file_name() {
                cp.join(name)
            } else {
                cp
            }
        } else {
            normalize_lexical(target)
        };

        if resolved.starts_with(&ws) || resolved.starts_with("/tmp") {
            Ok(())
        } else {
            Err(format!(
                "Path '{}' is outside workspace '{}' (switch to Full Access mode to allow external paths)",
                resolved.display(),
                ws.display()
            ))
        }
    }

    pub fn mark_verifications_stale(&self) {
        if let Ok(mut list) = self.verifications.lock() {
            for v in list.iter_mut() {
                v.stale = true;
            }
        }
    }

    pub fn record_verification(&self, command: String, exit_code: i32) {
        if let Ok(mut list) = self.verifications.lock() {
            list.push(VerificationRecord {
                command,
                passed: exit_code == 0,
                exit_code,
                stale: false,
                recorded_at: chrono::Utc::now().timestamp_millis(),
            });
            if list.len() > 24 {
                let excess = list.len() - 24;
                list.drain(0..excess);
            }
        }
    }

    pub fn redact(&self, text: &str) -> String {
        redact_secrets(text, &self.secrets)
    }
}

#[derive(Debug, Clone)]
pub struct ToolExecResult {
    pub ok: bool,
    pub output: String,
    pub title: String,
    pub kind: &'static str,
    pub plan_update: Option<Vec<PlanEntry>>,
    pub modified_path: Option<String>,
}

impl ToolExecResult {
    pub fn ok(kind: &'static str, title: impl Into<String>, output: impl Into<String>) -> Self {
        Self {
            ok: true,
            output: output.into(),
            title: title.into(),
            kind,
            plan_update: None,
            modified_path: None,
        }
    }

    pub fn err(kind: &'static str, title: impl Into<String>, output: impl Into<String>) -> Self {
        Self {
            ok: false,
            output: output.into(),
            title: title.into(),
            kind,
            plan_update: None,
            modified_path: None,
        }
    }
}

pub fn normalize_lexical(path: &Path) -> PathBuf {
    use std::path::Component;
    let mut out = PathBuf::new();
    for comp in path.components() {
        match comp {
            Component::CurDir => {}
            Component::ParentDir => {
                if !out.pop() {
                    out.push(comp);
                }
            }
            other => out.push(other),
        }
    }
    out
}

pub fn redact_secrets(text: &str, secrets: &[String]) -> String {
    let mut out = text.to_string();
    for secret in secrets {
        if secret.len() >= 8 && out.contains(secret.as_str()) {
            out = out.replace(secret.as_str(), "[REDACTED_SECRET]");
        }
    }
    out
}

pub fn tool_risk(name: &str, args: &Value) -> ToolRisk {
    match name {
        "read_file"
        | "list_dir"
        | "find_files"
        | "grep_search"
        | "file_history"
        | "read_tool_output"
        | "code_graph"
        | "web_search"
        | "web_fetch"
        | "load_skill"
        | "android_device_info"
        | "update_plan"
        | "ask_user" => ToolRisk::ReadOnly,
        "automation" => match args.get("action").and_then(Value::as_str).unwrap_or("list") {
            "list" => ToolRisk::ReadOnly,
            _ => ToolRisk::Shell,
        },
        "android_shell" => {
            if args.get("access").and_then(Value::as_str) == Some("root") {
                ToolRisk::Destructive
            } else {
                ToolRisk::Shell
            }
        }
        "android_notify" | "android_clipboard" | "android_open_url" => ToolRisk::WorkspaceWrite,
        "http_request" => {
            let m = args
                .get("method")
                .and_then(Value::as_str)
                .unwrap_or("GET")
                .trim();
            if m.eq_ignore_ascii_case("GET") || m.eq_ignore_ascii_case("HEAD") {
                ToolRisk::ReadOnly
            } else {
                ToolRisk::Shell
            }
        }
        "memory" => match args.get("action").and_then(Value::as_str).unwrap_or("recall") {
            "recall" | "list" => ToolRisk::ReadOnly,
            _ => ToolRisk::WorkspaceWrite,
        },
        "git" => match args.get("action").and_then(Value::as_str).unwrap_or("status") {
            "status" | "diff" | "log" | "show" | "branch" => ToolRisk::ReadOnly,
            "push" => ToolRisk::Shell,
            _ => ToolRisk::WorkspaceWrite,
        },
        "write_file" | "edit_file" | "apply_patch" | "move_file" | "file_restore" => {
            ToolRisk::WorkspaceWrite
        }
        "delete_file" => ToolRisk::Destructive,
        "shell_exec" => {
            let cmd = args.get("command").and_then(Value::as_str).unwrap_or("");
            if shell::is_destructive_command(cmd) {
                ToolRisk::Destructive
            } else if shell::is_readonly_command(cmd) {
                ToolRisk::ReadOnly
            } else {
                ToolRisk::Shell
            }
        }
        _ => ToolRisk::Shell,
    }
}

pub fn is_read_only_tool(name: &str, args: &Value) -> bool {
    tool_risk(name, args) == ToolRisk::ReadOnly
}

pub fn tool_display_title(name: &str, args: &Value) -> String {
    match name {
        "read_file" => format!("Read {}", args["path"].as_str().unwrap_or("file")),
        "write_file" => format!("Write {}", args["path"].as_str().unwrap_or("file")),
        "edit_file" => format!("Edit {}", args["path"].as_str().unwrap_or("file")),
        "apply_patch" => "Apply patch".to_string(),
        "list_dir" => format!("List {}", args["path"].as_str().unwrap_or(".")),
        "find_files" => format!("Find {}", args["pattern"].as_str().unwrap_or("*")),
        "grep_search" => format!("Grep {}", args["pattern"].as_str().unwrap_or("")),
        "move_file" => format!(
            "Move {} -> {}",
            args["from"].as_str().unwrap_or(""),
            args["to"].as_str().unwrap_or("")
        ),
        "delete_file" => format!("Delete {}", args["path"].as_str().unwrap_or("file")),
        "file_history" => "File checkpoints".to_string(),
        "file_restore" => format!("Restore {}", args["checkpoint_id"].as_str().unwrap_or("checkpoint")),
        "shell_exec" => {
            let cmd = args["command"].as_str().unwrap_or("").trim();
            let short: String = cmd.lines().next().unwrap_or(cmd).chars().take(64).collect();
            if short.is_empty() {
                "Run shell command".to_string()
            } else {
                format!("$ {short}")
            }
        }
        "git" => format!("git {}", args["action"].as_str().unwrap_or("status")),
        "update_plan" => "Update plan".to_string(),
        "memory" => format!("Memory {}", args["action"].as_str().unwrap_or("recall")),
        "read_tool_output" => format!(
            "Read output {}",
            args["tool_call_id"].as_str().unwrap_or("")
        ),
        "code_graph" => format!(
            "CodeGraph {}",
            args["action"].as_str().unwrap_or("repo_map")
        ),
        "web_search" => format!(
            "Search {}",
            args["query"]
                .as_str()
                .unwrap_or("")
                .chars()
                .take(42)
                .collect::<String>()
        ),
        "web_fetch" => format!(
            "Fetch {}",
            args["url"]
                .as_str()
                .unwrap_or("")
                .chars()
                .take(44)
                .collect::<String>()
        ),
        "http_request" => format!(
            "{} {}",
            args["method"].as_str().unwrap_or("GET"),
            args["url"]
                .as_str()
                .unwrap_or("")
                .chars()
                .take(40)
                .collect::<String>()
        ),
        "load_skill" => format!("Load skill {}", args["name"].as_str().unwrap_or("")),
        "automation" => format!("Automation {}", args["action"].as_str().unwrap_or("list")),
        "android_shell" => format!(
            "Android $ {}",
            args["command"]
                .as_str()
                .unwrap_or("")
                .lines()
                .next()
                .unwrap_or("")
                .chars()
                .take(44)
                .collect::<String>()
        ),
        "android_device_info" => "Android device info".to_string(),
        "android_notify" => format!("Notify {}", args["title"].as_str().unwrap_or("Sevensins")),
        "android_clipboard" => format!("Clipboard {}", args["action"].as_str().unwrap_or("read")),
        "android_open_url" => format!("Open URL {}", args["url"].as_str().unwrap_or("")),
        "ask_user" => args["question"]
            .as_str()
            .map(|q| q.chars().take(56).collect())
            .unwrap_or_else(|| "Ask user".to_string()),
        other => other.to_string(),
    }
}

pub fn all_tool_defs(read_only_only: bool) -> Vec<LlmToolDef> {
    let mut defs = vec![
        LlmToolDef {
            name: "read_file".into(),
            description: "Read a UTF-8 text file with 1-indexed line numbers. Supports optional start_line and end_line.".into(),
            parameters: json!({
                "type": "object",
                "properties": {
                    "path": { "type": "string", "description": "Relative or absolute path to file" },
                    "start_line": { "type": "integer", "description": "1-indexed start line (optional)" },
                    "end_line": { "type": "integer", "description": "1-indexed inclusive end line (optional)" }
                },
                "required": ["path"]
            }),
        },
        LlmToolDef {
            name: "list_dir".into(),
            description: "List files and subdirectories in a directory with pagination.".into(),
            parameters: json!({
                "type": "object",
                "properties": {
                    "path": { "type": "string", "description": "Directory path (defaults to workspace root)" },
                    "show_hidden": { "type": "boolean" },
                    "offset": { "type": "integer" },
                    "limit": { "type": "integer" }
                }
            }),
        },
        LlmToolDef {
            name: "find_files".into(),
            description: "Recursively find files matching a glob or substring pattern, respecting .gitignore.".into(),
            parameters: json!({
                "type": "object",
                "properties": {
                    "pattern": { "type": "string", "description": "Glob (e.g. '*.rs', '**/*.kt') or filename substring" },
                    "path": { "type": "string", "description": "Optional base directory" },
                    "limit": { "type": "integer", "description": "Max matches (default 80)" }
                },
                "required": ["pattern"]
            }),
        },
        LlmToolDef {
            name: "grep_search".into(),
            description: "Search file contents across the workspace using regex (powered by ripgrep when available).".into(),
            parameters: json!({
                "type": "object",
                "properties": {
                    "pattern": { "type": "string", "description": "Regex pattern to search for" },
                    "path": { "type": "string", "description": "Optional file or directory to scope the search" },
                    "glob": { "type": "string", "description": "Optional file glob filter (e.g. '*.kt')" },
                    "case_insensitive": { "type": "boolean" },
                    "limit": { "type": "integer", "description": "Max matching lines (default 80)" }
                },
                "required": ["pattern"]
            }),
        },
        LlmToolDef {
            name: "file_history".into(),
            description: "List durable file checkpoints recorded in this session so changes can be inspected or rewound.".into(),
            parameters: json!({
                "type": "object",
                "properties": {
                    "path": { "type": "string", "description": "Optional file path filter" },
                    "limit": { "type": "integer" }
                }
            }),
        },
        LlmToolDef {
            name: "read_tool_output".into(),
            description: "Read a slice of an earlier truncated tool output by tool_call_id without re-running the tool.".into(),
            parameters: json!({
                "type": "object",
                "properties": {
                    "tool_call_id": { "type": "string" },
                    "offset": { "type": "integer", "description": "Character offset (default 0)" },
                    "limit": { "type": "integer", "description": "Max characters (default 12000)" }
                },
                "required": ["tool_call_id"]
            }),
        },
        LlmToolDef {
            name: "update_plan".into(),
            description: "Publish or update a structured step-by-step plan shown in the UI.".into(),
            parameters: json!({
                "type": "object",
                "properties": {
                    "entries": {
                        "type": "array",
                        "items": {
                            "type": "object",
                            "properties": {
                                "content": { "type": "string" },
                                "status": { "type": "string", "enum": ["pending", "in_progress", "completed"] },
                                "priority": { "type": "string", "enum": ["low", "medium", "high"] }
                            },
                            "required": ["content", "status"]
                        }
                    }
                },
                "required": ["entries"]
            }),
        },
        LlmToolDef {
            name: "memory".into(),
            description: "Recall, save, or delete persistent structured memories (global or project-scoped, optional trigger keywords).".into(),
            parameters: json!({
                "type": "object",
                "properties": {
                    "action": { "type": "string", "enum": ["recall", "remember", "forget"] },
                    "query": { "type": "string", "description": "Search query for recall" },
                    "content": { "type": "string", "description": "Fact/preference/decision to save for remember" },
                    "folder": { "type": "string", "description": "Folder name (Profile, Preference, Project, Decision, Fact)" },
                    "scope": { "type": "string", "enum": ["global", "project"] },
                    "triggers": { "type": "array", "items": { "type": "string" } },
                    "only_when_triggered": { "type": "boolean" },
                    "pinned": { "type": "boolean" },
                    "id": { "type": "string", "description": "Memory ID for forget" }
                },
                "required": ["action"]
            }),
        },
        LlmToolDef {
            name: "git".into(),
            description: if read_only_only {
                "Inspect git repository state (status, diff, log, branch, show)."
            } else {
                "Run git operations (status, diff, log, branch, checkout, commit, pull, push)."
            }
            .into(),
            parameters: json!({
                "type": "object",
                "properties": {
                    "action": {
                        "type": "string",
                        "enum": if read_only_only {
                            vec!["status", "diff", "log", "branch", "show"]
                        } else {
                            vec!["status", "diff", "log", "branch", "show", "checkout", "commit", "pull", "push"]
                        }
                    },
                    "args": { "type": "array", "items": { "type": "string" } },
                    "message": { "type": "string", "description": "Commit message for commit action" },
                    "files": { "type": "array", "items": { "type": "string" }, "description": "Files to stage for commit" }
                },
                "required": ["action"]
            }),
        },
        LlmToolDef {
            name: "code_graph".into(),
            description: "Inspect repository architecture via multi-language symbol indexing: repo_map, find_symbol, find_references, or impact analysis (affected files and tests).".into(),
            parameters: json!({
                "type": "object",
                "properties": {
                    "action": { "type": "string", "enum": ["repo_map", "find_symbol", "find_references", "impact"] },
                    "symbol": { "type": "string", "description": "Symbol name for find_symbol or find_references" },
                    "file": { "type": "string", "description": "Target file path for impact analysis" },
                    "path": { "type": "string", "description": "Optional directory scope" },
                    "limit": { "type": "integer" }
                },
                "required": ["action"]
            }),
        },
        LlmToolDef {
            name: "web_search".into(),
            description: "Search the web across configured AI/web search providers (Exa, Tavily, Brave, Serper, Jina) with automatic keyless DuckDuckGo/Wikipedia fallthrough. Optionally read top pages for query-matched passages.".into(),
            parameters: json!({
                "type": "object",
                "properties": {
                    "query": { "type": "string" },
                    "provider": { "type": "string", "description": "Optional: auto, exa, tavily, brave, serper, jina, duckduckgo, wikipedia" },
                    "max_results": { "type": "integer", "description": "1 to 20 (default 8)" },
                    "read_top": { "type": "integer", "description": "0 to 4 top result pages to fetch and extract passages from" }
                },
                "required": ["query"]
            }),
        },
        LlmToolDef {
            name: "web_fetch".into(),
            description: "Fetch a public webpage or text endpoint (SSRF-guarded), convert HTML to clean readable text, and optionally extract passages matching a query.".into(),
            parameters: json!({
                "type": "object",
                "properties": {
                    "url": { "type": "string" },
                    "query": { "type": "string", "description": "Optional query to rank/extract matching passages" },
                    "offset": { "type": "integer" },
                    "limit": { "type": "integer" }
                },
                "required": ["url"]
            }),
        },
        LlmToolDef {
            name: "http_request".into(),
            description: "Send a raw HTTP request (GET/POST/PUT/PATCH/DELETE) to a public URL only (private/local IPs blocked).".into(),
            parameters: json!({
                "type": "object",
                "properties": {
                    "url": { "type": "string" },
                    "method": { "type": "string", "description": "HTTP method (default GET)" },
                    "headers": { "type": "object" },
                    "body": {}
                },
                "required": ["url"]
            }),
        },
        LlmToolDef {
            name: "browser_inspect".into(),
            description: "Headless Linux browser automation: open and render Markdown/DOM (Blood Browser, Chromium/Playwright, or HTTP fallback), capture PNG screenshot, or evaluate JS on a URL or localhost dev server.".into(),
            parameters: json!({
                "type": "object",
                "properties": {
                    "action": { "type": "string", "enum": ["open", "screenshot", "eval"], "description": "Default 'open'" },
                    "url": { "type": "string", "description": "Target http(s):// or http://localhost:... URL" },
                    "script": { "type": "string", "description": "JS expression for action='eval'" },
                    "output_path": { "type": "string", "description": "Output PNG path for action='screenshot'" }
                },
                "required": ["url"]
            }),
        },
        LlmToolDef {
            name: "load_skill".into(),
            description: "Load the full Markdown instructions of an installed skill by name.".into(),
            parameters: json!({
                "type": "object",
                "properties": {
                    "name": { "type": "string" }
                },
                "required": ["name"]
            }),
        },
        LlmToolDef {
            name: "propose_skill".into(),
            description: "Propose a newly learned reusable skill for user approval before saving it to the active Agent Profile. Use only for genuinely useful non-trivial workflows, build fixes, or project conventions.".into(),
            parameters: json!({
                "type": "object",
                "properties": {
                    "name": { "type": "string", "description": "Short descriptive skill name" },
                    "description": { "type": "string", "description": "One-sentence explanation of what the skill teaches and when to use it" },
                    "content": { "type": "string", "description": "Concise step-by-step reusable Markdown instructions" }
                },
                "required": ["name", "description", "content"]
            }),
        },
        LlmToolDef {
            name: "android_device_info".into(),
            description: "Query live Android host telemetry from the connected phone (model, Android version, battery, RAM, ABIs).".into(),
            parameters: json!({ "type": "object", "properties": {} }),
        },
        LlmToolDef {
            name: "automation".into(),
            description: "List, create, toggle, or delete autonomous scheduled tasks running inside sevensinsd.".into(),
            parameters: json!({
                "type": "object",
                "properties": {
                    "action": { "type": "string", "enum": ["list", "create", "toggle", "delete"] },
                    "id": { "type": "string" },
                    "name": { "type": "string" },
                    "prompt": { "type": "string" },
                    "schedule_kind": { "type": "string", "enum": ["interval", "hourly", "daily", "once"] },
                    "schedule_value": { "type": "string", "description": "Minutes for interval (e.g. '30'), HH:MM for daily (e.g. '09:00'), or '+15m'/RFC3339 for once" },
                    "quiet_start_hour": { "type": "integer" },
                    "quiet_end_hour": { "type": "integer" },
                    "enabled": { "type": "boolean" }
                },
                "required": ["action"]
            }),
        },
        LlmToolDef {
            name: "ask_user".into(),
            description: "Ask the user a structured question with selectable options when a material decision cannot be inferred.".into(),
            parameters: json!({
                "type": "object",
                "properties": {
                    "question": { "type": "string" },
                    "options": {
                        "type": "array",
                        "items": { "type": "string" },
                        "description": "2 to 5 concise options (put recommended option first)"
                    }
                },
                "required": ["question", "options"]
            }),
        },
    ];

    if !read_only_only {
        defs.extend([
            LlmToolDef {
                name: "write_file".into(),
                description: "Create or overwrite a UTF-8 file atomically. Automatically saves a durable gzip checkpoint before writing.".into(),
                parameters: json!({
                    "type": "object",
                    "properties": {
                        "path": { "type": "string" },
                        "content": { "type": "string" }
                    },
                    "required": ["path", "content"]
                }),
            },
            LlmToolDef {
                name: "edit_file".into(),
                description: "Replace an exact target snippet in an existing file atomically with checkpointing and unified diff output.".into(),
                parameters: json!({
                    "type": "object",
                    "properties": {
                        "path": { "type": "string" },
                        "old_text": { "type": "string" },
                        "new_text": { "type": "string" },
                        "replace_all": { "type": "boolean" }
                    },
                    "required": ["path", "old_text", "new_text"]
                }),
            },
            LlmToolDef {
                name: "apply_patch".into(),
                description: "Apply a multi-hunk unified diff patch to one or more files. Validates all hunks before writing and rolls back on failure.".into(),
                parameters: json!({
                    "type": "object",
                    "properties": {
                        "patch": { "type": "string", "description": "Standard unified diff (--- a/file, +++ b/file, @@ ... @@)" }
                    },
                    "required": ["patch"]
                }),
            },
            LlmToolDef {
                name: "move_file".into(),
                description: "Move or rename a file or folder within the workspace.".into(),
                parameters: json!({
                    "type": "object",
                    "properties": {
                        "from": { "type": "string" },
                        "to": { "type": "string" },
                        "overwrite": { "type": "boolean" }
                    },
                    "required": ["from", "to"]
                }),
            },
            LlmToolDef {
                name: "delete_file".into(),
                description: "Delete a file (with durable checkpoint) or empty/non-protected folder.".into(),
                parameters: json!({
                    "type": "object",
                    "properties": {
                        "path": { "type": "string" }
                    },
                    "required": ["path"]
                }),
            },
            LlmToolDef {
                name: "file_restore".into(),
                description: "Restore a file back to its state before or after a recorded checkpoint ID.".into(),
                parameters: json!({
                    "type": "object",
                    "properties": {
                        "checkpoint_id": { "type": "string" },
                        "target": { "type": "string", "enum": ["before", "after"], "description": "Default 'before'" }
                    },
                    "required": ["checkpoint_id"]
                }),
            },
            LlmToolDef {
                name: "shell_exec".into(),
                description: "Execute a bash command inside the real Linux workspace with timeout and process-group cleanup.".into(),
                parameters: json!({
                    "type": "object",
                    "properties": {
                        "command": { "type": "string" },
                        "cwd": { "type": "string", "description": "Optional working directory override" },
                        "timeout_secs": { "type": "integer", "description": "Timeout in seconds (default 120, max 600)" }
                    },
                    "required": ["command"]
                }),
            },
            LlmToolDef {
                name: "android_shell".into(),
                description: "Execute a shell command directly on the Android host device via the connected Sevensins APK bridge (access='normal' or 'root').".into(),
                parameters: json!({
                    "type": "object",
                    "properties": {
                        "command": { "type": "string" },
                        "access": { "type": "string", "enum": ["normal", "root"], "description": "Default 'normal'" },
                        "timeout_secs": { "type": "integer" }
                    },
                    "required": ["command"]
                }),
            },
            LlmToolDef {
                name: "android_notify".into(),
                description: "Post a notification directly on the Android phone.".into(),
                parameters: json!({
                    "type": "object",
                    "properties": {
                        "title": { "type": "string" },
                        "body": { "type": "string" }
                    },
                    "required": ["title", "body"]
                }),
            },
            LlmToolDef {
                name: "android_clipboard".into(),
                description: "Read or write text on the Android device clipboard.".into(),
                parameters: json!({
                    "type": "object",
                    "properties": {
                        "action": { "type": "string", "enum": ["read", "write"] },
                        "text": { "type": "string", "description": "Text to copy when action='write'" }
                    },
                    "required": ["action"]
                }),
            },
            LlmToolDef {
                name: "android_open_url".into(),
                description: "Open a public or localhost URL in the phone browser.".into(),
                parameters: json!({
                    "type": "object",
                    "properties": {
                        "url": { "type": "string" }
                    },
                    "required": ["url"]
                }),
            },
        ]);
    }

    defs
}

pub async fn execute_tool(name: &str, args: &Value, ctx: &ToolContext) -> ToolExecResult {
    let mut result = match name {
        "read_file" => fs::read_file(args, ctx),
        "write_file" => fs::write_file(args, ctx),
        "edit_file" => fs::edit_file(args, ctx),
        "apply_patch" => fs::apply_patch(args, ctx),
        "list_dir" => fs::list_dir(args, ctx),
        "find_files" => fs::find_files(args, ctx),
        "grep_search" => fs::grep_search(args, ctx).await,
        "move_file" => fs::move_file(args, ctx),
        "delete_file" => fs::delete_file(args, ctx),
        "file_history" => fs::file_history(args, ctx),
        "file_restore" => fs::file_restore(args, ctx),
        "shell_exec" => shell::shell_exec(args, ctx).await,
        "git" => git::git_tool(args, ctx).await,
        "code_graph" => codegraph::code_graph_tool(args, ctx),
        "web_search" => web::web_search(args, ctx).await,
        "web_fetch" => web::web_fetch(args, ctx).await,
        "http_request" => web::http_request(args, ctx).await,
        "browser_inspect" => web::browser_inspect(args, ctx).await,
        "load_skill" => {
            let sname = args.get("name").and_then(Value::as_str).unwrap_or("");
            let active = crate::profiles::active_profile_meta(&ctx.paths);
            let prof_hit = crate::profiles::load_profile_skills(&ctx.paths, &active.id)
                .into_iter()
                .filter(|s| s.enabled)
                .find(|s| s.name.eq_ignore_ascii_case(sname) || s.slug.eq_ignore_ascii_case(sname));
            if let Some(sk) = prof_hit {
                ToolExecResult::ok(
                    "read",
                    format!("Skill {}", sk.name),
                    format!("# {}\n{}\n\n{}", sk.name, sk.description, sk.content),
                )
            } else {
                match crate::engine::hooks::load_skill_markdown(&ctx.paths, &ctx.cwd, sname) {
                    Ok(md) => ToolExecResult::ok("read", format!("Skill {sname}"), md),
                    Err(e) => ToolExecResult::err("read", format!("Skill {sname}"), e),
                }
            }
        }
        "propose_skill" => {
            let sname = args.get("name").and_then(Value::as_str).unwrap_or("");
            let desc = args.get("description").and_then(Value::as_str).unwrap_or("");
            let content = args.get("content").and_then(Value::as_str).unwrap_or("");
            match crate::profiles::queue_skill_proposal(&ctx.paths, &ctx.session_id, sname, desc, content) {
                Ok(Some(prop)) => ToolExecResult::ok(
                    "skill",
                    format!("Proposed skill: {}", prop.name),
                    format!(
                        "Queued skill '{}' for user approval (id: {}). Do not assume it is installed until the user clicks Add.",
                        prop.name, prop.id
                    ),
                ),
                Ok(None) => ToolExecResult::ok(
                    "skill",
                    "Skill proposal skipped",
                    "Skill was skipped (auto-learn disabled, already installed, or duplicate pending proposal).",
                ),
                Err(e) => ToolExecResult::err("skill", "Skill proposal failed", e),
            }
        }
        "automation" => crate::engine::scheduler::run_automation_tool(
            args,
            &ctx.db,
            &ctx.cwd.to_string_lossy(),
            &ctx.session_id,
        ),
        "update_plan" => run_update_plan(args),
        "memory" => run_memory_tool(args, ctx),
        "read_tool_output" => run_read_tool_output(args, ctx),
        other => ToolExecResult::err("tool", other, format!("Unknown tool: {other}")),
    };

    if result.modified_path.is_some() {
        ctx.mark_verifications_stale();
    }

    result.output = ctx.redact(&result.output);
    if let Ok(mut map) = ctx.tool_outputs.lock() {
        map.insert(ctx.tool_call_id.clone(), result.output.clone());
    }
    result
}

fn run_update_plan(args: &Value) -> ToolExecResult {
    let entries: Vec<PlanEntry> = args
        .get("entries")
        .and_then(Value::as_array)
        .map(|arr| {
            arr.iter()
                .filter_map(|e| {
                    let content = e.get("content").and_then(Value::as_str)?.trim().to_string();
                    if content.is_empty() {
                        return None;
                    }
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
                .collect()
        })
        .unwrap_or_default();

    let count = entries.len();
    let mut res = ToolExecResult::ok(
        "plan",
        format!("Updated plan ({count} steps)"),
        format!("Plan updated with {count} entries."),
    );
    res.plan_update = Some(entries);
    res
}

fn run_memory_tool(args: &Value, ctx: &ToolContext) -> ToolExecResult {
    let action = args.get("action").and_then(Value::as_str).unwrap_or("recall");
    let cwd_str = ctx.cwd.to_string_lossy().to_string();

    match action {
        "recall" => {
            let query = args
                .get("query")
                .and_then(Value::as_str)
                .unwrap_or("")
                .trim()
                .to_ascii_lowercase();
            match ctx.db.list_memories(Some(&cwd_str)) {
                Ok(items) => {
                    let matched: Vec<&StructuredMemory> = items
                        .iter()
                        .filter(|m| {
                            if query.is_empty() {
                                return true;
                            }
                            m.content.to_ascii_lowercase().contains(&query)
                                || m.folder.to_ascii_lowercase().contains(&query)
                                || m.triggers
                                    .iter()
                                    .any(|t| t.to_ascii_lowercase().contains(&query))
                        })
                        .take(25)
                        .collect();
                    if matched.is_empty() {
                        ToolExecResult::ok("memory", "Recall memory", "No matching memories found.")
                    } else {
                        let lines: Vec<String> = matched
                            .iter()
                            .map(|m| {
                                format!(
                                    "- [{} | {} | {}] {}",
                                    m.id, m.folder, m.scope, m.content
                                )
                            })
                            .collect();
                        ToolExecResult::ok("memory", "Recall memory", lines.join("\n"))
                    }
                }
                Err(e) => ToolExecResult::err("memory", "Recall memory", e),
            }
        }
        "remember" => {
            let content = args
                .get("content")
                .and_then(Value::as_str)
                .unwrap_or("")
                .trim()
                .to_string();
            if content.is_empty() {
                return ToolExecResult::err("memory", "Remember", "content is required");
            }
            let folder = args
                .get("folder")
                .and_then(Value::as_str)
                .unwrap_or("Fact")
                .trim()
                .to_string();
            let scope = match args.get("scope").and_then(Value::as_str).unwrap_or("global") {
                "project" => "project".to_string(),
                _ => "global".to_string(),
            };
            let triggers: Vec<String> = args
                .get("triggers")
                .and_then(Value::as_array)
                .map(|a| {
                    a.iter()
                        .filter_map(|v| v.as_str().map(|s| s.trim().to_string()))
                        .filter(|s| !s.is_empty())
                        .take(12)
                        .collect()
                })
                .unwrap_or_default();
            let only_when_triggered = args
                .get("only_when_triggered")
                .and_then(Value::as_bool)
                .unwrap_or(false);
            let pinned = args.get("pinned").and_then(Value::as_bool).unwrap_or(false);
            let now = chrono::Utc::now().timestamp_millis();
            let id = format!("mem-{}", &uuid::Uuid::new_v4().to_string()[..10]);
            let mem = StructuredMemory {
                id: id.clone(),
                folder: if folder.is_empty() { "Fact".into() } else { folder },
                scope: scope.clone(),
                project_cwd: if scope == "project" { cwd_str } else { String::new() },
                content,
                triggers,
                only_when_triggered,
                pinned,
                created_at: now,
                updated_at: now,
            };
            match ctx.db.upsert_memory(&mem) {
                Ok(()) => ToolExecResult::ok(
                    "memory",
                    format!("Saved memory {id}"),
                    format!("Saved structured memory '{id}' in folder '{}' ({scope}).", mem.folder),
                ),
                Err(e) => ToolExecResult::err("memory", "Remember", e),
            }
        }
        "forget" => {
            let id = args.get("id").and_then(Value::as_str).unwrap_or("").trim();
            if id.is_empty() {
                return ToolExecResult::err("memory", "Forget", "id is required");
            }
            match ctx.db.delete_memory(id) {
                Ok(true) => ToolExecResult::ok("memory", format!("Forgot {id}"), format!("Deleted memory {id}.")),
                Ok(false) => ToolExecResult::err("memory", "Forget", format!("Memory '{id}' not found.")),
                Err(e) => ToolExecResult::err("memory", "Forget", e),
            }
        }
        other => ToolExecResult::err("memory", "Memory", format!("Unsupported memory action: {other}")),
    }
}

fn run_read_tool_output(args: &Value, ctx: &ToolContext) -> ToolExecResult {
    let tid = args
        .get("tool_call_id")
        .and_then(Value::as_str)
        .unwrap_or("")
        .trim();
    if tid.is_empty() {
        return ToolExecResult::err("read", "Read tool output", "tool_call_id is required");
    }
    let offset = args.get("offset").and_then(Value::as_u64).unwrap_or(0) as usize;
    let limit = args
        .get("limit")
        .and_then(Value::as_u64)
        .unwrap_or(12_000)
        .clamp(256, 40_000) as usize;

    let guard = match ctx.tool_outputs.lock() {
        Ok(g) => g,
        Err(_) => return ToolExecResult::err("read", "Read tool output", "Output store unavailable"),
    };
    let Some(full) = guard.get(tid) else {
        return ToolExecResult::err(
            "read",
            "Read tool output",
            format!("No saved output found for tool_call_id '{tid}'."),
        );
    };
    let chars: Vec<char> = full.chars().collect();
    if offset >= chars.len() {
        return ToolExecResult::ok(
            "read",
            format!("Output {tid}"),
            format!("Offset {offset} is past end of output (total {} chars).", chars.len()),
        );
    }
    let end = (offset + limit).min(chars.len());
    let slice: String = chars[offset..end].iter().collect();
    let footer = if end < chars.len() {
        format!("\n\n[Showing chars {offset}..{end} of {} — pass offset={end} for more]", chars.len())
    } else {
        format!("\n\n[Showing chars {offset}..{end} of {} (end)]", chars.len())
    };
    ToolExecResult::ok("read", format!("Output {tid}"), format!("{slice}{footer}"))
}
