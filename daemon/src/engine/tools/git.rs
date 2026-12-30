//! Safe structured Git tool (status, diff, log, branch, checkout, commit, pull, push).

use super::{ToolContext, ToolExecResult};
use serde_json::Value;
use std::process::Stdio;
use std::time::Duration;
use tokio::process::Command;

pub async fn git_tool(args: &Value, ctx: &ToolContext) -> ToolExecResult {
    let action = args.get("action").and_then(Value::as_str).unwrap_or("status");
    let extra: Vec<String> = args
        .get("args")
        .and_then(Value::as_array)
        .map(|a| {
            a.iter()
                .filter_map(|v| v.as_str().map(str::to_string))
                .collect()
        })
        .unwrap_or_default();

    let title = format!("git {action}");
    match action {
        "status" => run_git(&ctx.cwd, &["status", "--short", "--branch"], &title).await,
        "diff" => {
            let mut argv = vec!["diff".to_string(), "--no-color".to_string()];
            argv.extend(extra);
            run_git_owned(&ctx.cwd, &argv, &title).await
        }
        "log" => {
            let mut argv = vec![
                "log".to_string(),
                "--oneline".to_string(),
                "-n".to_string(),
                "20".to_string(),
            ];
            if !extra.is_empty() {
                argv = vec!["log".to_string()];
                argv.extend(extra);
            }
            run_git_owned(&ctx.cwd, &argv, &title).await
        }
        "show" => {
            let mut argv = vec!["show".to_string(), "--stat".to_string()];
            argv.extend(extra);
            run_git_owned(&ctx.cwd, &argv, &title).await
        }
        "branch" => {
            let mut argv = vec!["branch".to_string()];
            if extra.is_empty() {
                argv.push("-a".to_string());
            } else {
                argv.extend(extra);
            }
            run_git_owned(&ctx.cwd, &argv, &title).await
        }
        "checkout" => {
            if extra.is_empty() {
                return ToolExecResult::err("git", title, "Provide branch/ref in args");
            }
            let mut argv = vec!["checkout".to_string()];
            argv.extend(extra);
            run_git_owned(&ctx.cwd, &argv, &title).await
        }
        "commit" => {
            let msg = args
                .get("message")
                .and_then(Value::as_str)
                .unwrap_or("")
                .trim();
            if msg.is_empty() {
                return ToolExecResult::err("git", title, "commit message is required");
            }
            ensure_git_identity(&ctx.cwd).await;
            let files: Vec<String> = args
                .get("files")
                .and_then(Value::as_array)
                .map(|a| {
                    a.iter()
                        .filter_map(|v| v.as_str().map(str::to_string))
                        .collect()
                })
                .unwrap_or_default();
            if !files.is_empty() {
                let mut add_args = vec!["add".to_string(), "--".to_string()];
                add_args.extend(files);
                let add_res = run_git_owned(&ctx.cwd, &add_args, "git add").await;
                if !add_res.ok {
                    return add_res;
                }
            }
            run_git_owned(&ctx.cwd, &["commit".into(), "-m".into(), msg.into()], &title).await
        }
        "pull" => {
            let mut argv = vec!["pull".to_string()];
            argv.extend(extra);
            run_git_owned(&ctx.cwd, &argv, &title).await
        }
        "push" => {
            if extra
                .iter()
                .any(|a| a == "-f" || a == "--force" || a == "--force-with-lease")
            {
                return ToolExecResult::err(
                    "git",
                    title,
                    "Force-push is blocked in git tool for safety.",
                );
            }
            let mut argv = vec!["push".to_string()];
            argv.extend(extra);
            run_git_owned(&ctx.cwd, &argv, &title).await
        }
        other => ToolExecResult::err("git", title, format!("Unsupported git action: {other}")),
    }
}

async fn ensure_git_identity(cwd: &std::path::Path) {
    let has_name = Command::new("git")
        .args(["config", "user.name"])
        .current_dir(cwd)
        .stdout(Stdio::piped())
        .stderr(Stdio::null())
        .output()
        .await
        .is_ok_and(|o| o.status.success() && !String::from_utf8_lossy(&o.stdout).trim().is_empty());
    if !has_name {
        let _ = Command::new("git")
            .args(["config", "user.name", "Sevensins"])
            .current_dir(cwd)
            .status()
            .await;
    }
    let has_email = Command::new("git")
        .args(["config", "user.email"])
        .current_dir(cwd)
        .stdout(Stdio::piped())
        .stderr(Stdio::null())
        .output()
        .await
        .is_ok_and(|o| o.status.success() && !String::from_utf8_lossy(&o.stdout).trim().is_empty());
    if !has_email {
        let _ = Command::new("git")
            .args(["config", "user.email", "sevensins@local"])
            .current_dir(cwd)
            .status()
            .await;
    }
}

async fn run_git(cwd: &std::path::Path, args: &[&str], title: &str) -> ToolExecResult {
    let owned: Vec<String> = args.iter().map(|s| (*s).to_string()).collect();
    run_git_owned(cwd, &owned, title).await
}

async fn run_git_owned(cwd: &std::path::Path, args: &[String], title: &str) -> ToolExecResult {
    let out = tokio::time::timeout(
        Duration::from_secs(45),
        Command::new("git")
            .args(args)
            .current_dir(cwd)
            .stdin(Stdio::null())
            .stdout(Stdio::piped())
            .stderr(Stdio::piped())
            .output(),
    )
    .await;

    match out {
        Ok(Ok(o)) => {
            let stdout = String::from_utf8_lossy(&o.stdout);
            let stderr = String::from_utf8_lossy(&o.stderr);
            let mut body = stdout.trim_end().to_string();
            if !stderr.trim().is_empty() {
                if !body.is_empty() {
                    body.push('\n');
                }
                body.push_str(stderr.trim_end());
            }
            if body.is_empty() {
                body = "(clean / no output)".to_string();
            }
            if body.len() > 16_000 {
                let mut end = 16_000;
                while end > 0 && !body.is_char_boundary(end) {
                    end -= 1;
                }
                body.truncate(end);
                body.push_str("\n...[truncated]");
            }
            if o.status.success() {
                ToolExecResult::ok("git", title, body)
            } else {
                ToolExecResult::err("git", title, body)
            }
        }
        Ok(Err(e)) => ToolExecResult::err("git", title, format!("git failed: {e}")),
        Err(_) => ToolExecResult::err("git", title, "git command timed out"),
    }
}
