//! Native Linux shell execution with isolated process groups, clean killpg
//! cancellation/timeout, secret redaction, and build/test verification tracking.

use super::{ToolContext, ToolExecResult};
use serde_json::Value;
use std::process::Stdio;
use std::time::Duration;
use tokio::io::AsyncReadExt;
use tokio::process::Command;

const MAX_INLINE_OUTPUT: usize = 16_000;

pub fn is_destructive_command(cmd: &str) -> bool {
    let lower = cmd.to_ascii_lowercase();
    lower.contains("rm -rf /")
        || lower.contains("rm -fr /")
        || lower.contains("mkfs")
        || lower.contains("dd if=")
        || lower.contains(":(){")
        || lower.contains("shutdown")
        || lower.contains("reboot")
        || lower.contains("git push --force")
        || lower.contains("git push -f")
        || lower.contains("git reset --hard")
}

pub fn is_readonly_command(cmd: &str) -> bool {
    let trimmed = cmd.trim();
    if trimmed.is_empty()
        || trimmed.contains('>')
        || trimmed.contains('|')
        || trimmed.contains(';')
        || trimmed.contains("&&")
        || trimmed.contains("$(")
        || trimmed.contains('`')
    {
        return false;
    }
    let first = trimmed.split_whitespace().next().unwrap_or("");
    matches!(
        first,
        "ls" | "pwd" | "cat" | "head" | "tail" | "wc" | "which" | "uname" | "whoami" | "id" | "df" | "free" | "ps" | "rg" | "fd" | "find"
    )
}

fn is_verification_command(cmd: &str) -> bool {
    let lower = cmd.to_ascii_lowercase();
    let patterns = [
        "cargo test",
        "cargo check",
        "cargo build",
        "cargo clippy",
        "gradle ",
        "./gradlew ",
        "npm test",
        "npm run build",
        "npm run lint",
        "pnpm test",
        "yarn test",
        "pytest",
        "go test",
        "go build",
        "make test",
        "make check",
        "tsc ",
        "eslint",
    ];
    patterns.iter().any(|p| lower.contains(p))
}

pub async fn shell_exec(args: &Value, ctx: &ToolContext) -> ToolExecResult {
    let cmd_str = match args.get("command").and_then(Value::as_str) {
        Some(c) if !c.trim().is_empty() => c.trim(),
        _ => return ToolExecResult::err("execute", "Shell", "command is required"),
    };
    let short_cmd: String = cmd_str.lines().next().unwrap_or(cmd_str).chars().take(60).collect();
    let title = format!("$ {short_cmd}");

    let exec_cwd = match args.get("cwd").and_then(Value::as_str).map(str::trim).filter(|s| !s.is_empty()) {
        Some(raw) => match ctx.resolve_path(raw) {
            Ok(p) => {
                if let Err(e) = ctx.ensure_within_workspace(&p) {
                    return ToolExecResult::err("execute", title, e);
                }
                p
            }
            Err(e) => return ToolExecResult::err("execute", title, e),
        },
        None => ctx.cwd.clone(),
    };

    if !exec_cwd.is_dir() {
        return ToolExecResult::err(
            "execute",
            title,
            format!("Working directory does not exist: {}", exec_cwd.display()),
        );
    }

    let timeout_secs = args
        .get("timeout_secs")
        .and_then(Value::as_u64)
        .unwrap_or(120)
        .clamp(5, 600);

    let mut command = Command::new("bash");
    command
        .args(["-lc", cmd_str])
        .current_dir(&exec_cwd)
        .env("HOME", &ctx.paths.home_dir)
        .env("NO_COLOR", "1")
        .env("TERM", "dumb")
        .stdin(Stdio::null())
        .stdout(Stdio::piped())
        .stderr(Stdio::piped())
        .kill_on_drop(true);

    let path_val = format!(
        "{}:/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin",
        ctx.paths.bin_dir.to_string_lossy(),
    );
    command.env("PATH", path_val);

    // Put the shell into its own process group so timeout/cancel kills the whole tree.
    #[cfg(unix)]
    unsafe {
        command.pre_exec(|| {
            libc::setsid();
            Ok(())
        });
    }

    let mut child = match command.spawn() {
        Ok(c) => c,
        Err(e) => return ToolExecResult::err("execute", title, format!("Failed to spawn bash: {e}")),
    };
    let child_pid = child.id().map(|p| p as i32);

    let mut stdout_pipe = child.stdout.take();
    let mut stderr_pipe = child.stderr.take();

    let out_task = tokio::spawn(async move {
        let mut buf = Vec::new();
        if let Some(ref mut r) = stdout_pipe {
            let _ = r.take(512 * 1024).read_to_end(&mut buf).await;
        }
        buf
    });
    let err_task = tokio::spawn(async move {
        let mut buf = Vec::new();
        if let Some(ref mut r) = stderr_pipe {
            let _ = r.take(512 * 1024).read_to_end(&mut buf).await;
        }
        buf
    });

    let mut cancel_rx = ctx.cancel_rx.clone();
    let status_res = tokio::select! {
        biased;
        _ = async {
            while !*cancel_rx.borrow() {
                if cancel_rx.changed().await.is_err() {
                    std::future::pending::<()>().await;
                }
            }
        } => {
            kill_process_group(child_pid);
            let _ = child.kill().await;
            let _ = child.wait().await;
            return ToolExecResult::err("execute", title, "Command cancelled by user.");
        }
        w = tokio::time::timeout(Duration::from_secs(timeout_secs), child.wait()) => {
            match w {
                Ok(Ok(status)) => status,
                Ok(Err(e)) => {
                    kill_process_group(child_pid);
                    return ToolExecResult::err("execute", title, format!("Wait error: {e}"));
                }
                Err(_) => {
                    kill_process_group(child_pid);
                    let _ = child.kill().await;
                    let _ = child.wait().await;
                    return ToolExecResult::err(
                        "execute",
                        title,
                        format!("Command timed out after {timeout_secs}s (process group terminated)."),
                    );
                }
            }
        }
    };

    let stdout_bytes = out_task.await.unwrap_or_default();
    let stderr_bytes = err_task.await.unwrap_or_default();
    let stdout_s = String::from_utf8_lossy(&stdout_bytes);
    let stderr_s = String::from_utf8_lossy(&stderr_bytes);

    let exit_code = status_res.code().unwrap_or(-1);
    if is_verification_command(cmd_str) {
        ctx.record_verification(short_cmd.clone(), exit_code);
    }

    let mut combined = String::new();
    if !stdout_s.trim().is_empty() {
        combined.push_str(stdout_s.trim_end());
    }
    if !stderr_s.trim().is_empty() {
        if !combined.is_empty() {
            combined.push_str("\n--- stderr ---\n");
        }
        combined.push_str(stderr_s.trim_end());
    }
    if combined.is_empty() {
        combined = format!("(no output, exit code {exit_code})");
    } else {
        combined.push_str(&format!("\n[exit code: {exit_code}]"));
    }

    // Store full output in ctx for read_tool_output paging, return bounded slice to LLM.
    let full_redacted = ctx.redact(&combined);
    if let Ok(mut map) = ctx.tool_outputs.lock() {
        map.insert(ctx.tool_call_id.clone(), full_redacted.clone());
    }
    let display = if full_redacted.len() > MAX_INLINE_OUTPUT {
        let head = &full_redacted[..floor_char_boundary(&full_redacted, MAX_INLINE_OUTPUT / 2)];
        let tail_start = ceil_char_boundary(&full_redacted, full_redacted.len().saturating_sub(MAX_INLINE_OUTPUT / 2));
        let tail = &full_redacted[tail_start..];
        format!(
            "{head}\n\n... [truncated {} chars — call read_tool_output with tool_call_id='{}'] ...\n\n{tail}",
            full_redacted.len() - MAX_INLINE_OUTPUT,
            ctx.tool_call_id
        )
    } else {
        full_redacted
    };

    if exit_code == 0 {
        ToolExecResult::ok("execute", title, display)
    } else {
        ToolExecResult::err("execute", format!("{title} (exit {exit_code})"), display)
    }
}

fn kill_process_group(pid: Option<i32>) {
    #[cfg(unix)]
    if let Some(p) = pid.filter(|&p| p > 1) {
        unsafe {
            libc::kill(-p, libc::SIGTERM);
        }
        std::thread::sleep(Duration::from_millis(80));
        unsafe {
            libc::kill(-p, libc::SIGKILL);
        }
    }
}

fn floor_char_boundary(s: &str, mut idx: usize) -> usize {
    idx = idx.min(s.len());
    while idx > 0 && !s.is_char_boundary(idx) {
        idx -= 1;
    }
    idx
}

fn ceil_char_boundary(s: &str, mut idx: usize) -> usize {
    idx = idx.min(s.len());
    while idx < s.len() && !s.is_char_boundary(idx) {
        idx += 1;
    }
    idx
}
