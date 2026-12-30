//! Workspace filesystem tools with atomic writes, unified diff patching,
//! .gitignore-aware search, and durable SQLite gzip checkpoints.

use super::{ToolContext, ToolExecResult};
use crate::config::atomic_write;
use crate::engine::db::sha256_hex;
use globset::GlobBuilder;
use ignore::WalkBuilder;
use regex::RegexBuilder;
use serde_json::Value;
use similar::{ChangeTag, TextDiff};
use std::fs;
use std::os::unix::fs::PermissionsExt;
use std::path::{Path, PathBuf};
use tokio::process::Command;

const MAX_READ_BYTES: usize = 512 * 1024;
const MAX_OUTPUT_CHARS: usize = 24_000;

const PROTECTED_DELETE_ROOTS: &[&str] = &[
    "/", "/bin", "/boot", "/dev", "/etc", "/home", "/lib", "/lib64", "/mnt",
    "/mnt/android", "/opt", "/proc", "/root", "/root/workspace", "/run",
    "/sbin", "/srv", "/storage", "/storage/emulated", "/storage/emulated/0",
    "/sys", "/tmp", "/usr", "/var",
];

pub fn read_file(args: &Value, ctx: &ToolContext) -> ToolExecResult {
    let raw = args.get("path").and_then(Value::as_str).unwrap_or("");
    let path = match ctx.resolve_path(raw) {
        Ok(p) => p,
        Err(e) => return ToolExecResult::err("read", "Read file", e),
    };
    let title = format!("Read {}", short_rel(&ctx.cwd, &path));
    if let Err(e) = ctx.ensure_within_workspace(&path) {
        return ToolExecResult::err("read", title, e);
    }
    let meta = match fs::metadata(&path) {
        Ok(m) if m.is_file() => m,
        Ok(_) => return ToolExecResult::err("read", title, "Path is a directory, not a file"),
        Err(e) => return ToolExecResult::err("read", title, format!("Cannot read file: {e}")),
    };
    if meta.len() > 8 * 1024 * 1024 {
        return ToolExecResult::err("read", title, format!("File too large ({} bytes)", meta.len()));
    }
    let bytes = match fs::read(&path) {
        Ok(b) => b,
        Err(e) => return ToolExecResult::err("read", title, format!("Read error: {e}")),
    };
    if bytes.iter().take(4096).any(|&b| b == 0) {
        return ToolExecResult::err("read", title, "Binary file cannot be read as UTF-8 text");
    }
    let text = match String::from_utf8(bytes) {
        Ok(s) => s,
        Err(_) => return ToolExecResult::err("read", title, "File is not valid UTF-8"),
    };

    let lines: Vec<&str> = text.lines().collect();
    let total = lines.len();
    let start = args
        .get("start_line")
        .and_then(Value::as_u64)
        .unwrap_or(1)
        .max(1) as usize;
    let end = args
        .get("end_line")
        .and_then(Value::as_u64)
        .map(|e| e as usize)
        .unwrap_or_else(|| (start + 499).min(total.max(1)));

    if total == 0 {
        return ToolExecResult::ok("read", title, "(empty file)");
    }
    if start > total {
        return ToolExecResult::ok(
            "read",
            title,
            format!("start_line {start} exceeds total lines ({total})."),
        );
    }

    let capped_end = end.min(total).min(start + 799);
    let mut out = format!("File: {} (lines {start}-{capped_end} of {total})\n", short_rel(&ctx.cwd, &path));
    for idx in (start - 1)..capped_end {
        out.push_str(&format!("{:>5} | {}\n", idx + 1, lines[idx]));
        if out.len() > MAX_READ_BYTES {
            out.push_str("\n[Truncated at 512 KB slice limit — narrow start_line/end_line]");
            break;
        }
    }
    if capped_end < total {
        out.push_str(&format!(
            "\n[More lines available: call read_file with start_line={}]",
            capped_end + 1
        ));
    }
    ToolExecResult::ok("read", title, out)
}

pub fn write_file(args: &Value, ctx: &ToolContext) -> ToolExecResult {
    let raw = args.get("path").and_then(Value::as_str).unwrap_or("");
    let content = match args.get("content").and_then(Value::as_str) {
        Some(c) => c,
        None => return ToolExecResult::err("edit", "Write file", "content is required"),
    };
    let path = match ctx.resolve_path(raw) {
        Ok(p) => p,
        Err(e) => return ToolExecResult::err("edit", "Write file", e),
    };
    let title = format!("Write {}", short_rel(&ctx.cwd, &path));
    if let Err(e) = ctx.ensure_within_workspace(&path) {
        return ToolExecResult::err("edit", title, e);
    }
    if path.is_dir() {
        return ToolExecResult::err("edit", title, "Target path is a directory");
    }

    let before_bytes = fs::read(&path).ok();
    if let Some(ref b) = before_bytes {
        if b.iter().take(4096).any(|&byte| byte == 0) {
            return ToolExecResult::err("edit", title, "Refusing to overwrite binary file");
        }
    }
    let before_text = before_bytes
        .as_deref()
        .and_then(|b| std::str::from_utf8(b).ok())
        .unwrap_or("");
    let (added, deleted, diff_preview) = compute_diff_stats(before_text, content, &short_rel(&ctx.cwd, &path));

    let mode = fs::metadata(&path)
        .map(|m| m.permissions().mode() & 0o777)
        .unwrap_or(0o644);

    if let Err(e) = atomic_write(&path, content.as_bytes(), mode) {
        return ToolExecResult::err("edit", title, format!("Atomic write failed: {e}"));
    }

    let cp_note = match ctx.db.record_checkpoint(
        &ctx.session_id,
        &ctx.message_id,
        &ctx.tool_call_id,
        &path.to_string_lossy(),
        before_bytes.as_deref(),
        Some(content.as_bytes()),
        added,
        deleted,
    ) {
        Ok(cp) => format!(" (checkpoint: {})", cp.id),
        Err(_) => String::new(),
    };

    let mut res = ToolExecResult::ok(
        "edit",
        format!("{title} (+{added}/-{deleted})"),
        format!("Wrote {} (+{added}/-{deleted} lines){cp_note}\n\n{diff_preview}", short_rel(&ctx.cwd, &path)),
    );
    res.modified_path = Some(path.to_string_lossy().to_string());
    res
}

pub fn edit_file(args: &Value, ctx: &ToolContext) -> ToolExecResult {
    let raw = args.get("path").and_then(Value::as_str).unwrap_or("");
    let old_text = match args.get("old_text").and_then(Value::as_str) {
        Some(s) if !s.is_empty() => s,
        _ => return ToolExecResult::err("edit", "Edit file", "old_text must be non-empty"),
    };
    let new_text = match args.get("new_text").and_then(Value::as_str) {
        Some(s) => s,
        None => return ToolExecResult::err("edit", "Edit file", "new_text is required"),
    };
    let replace_all = args.get("replace_all").and_then(Value::as_bool).unwrap_or(false);

    let path = match ctx.resolve_path(raw) {
        Ok(p) => p,
        Err(e) => return ToolExecResult::err("edit", "Edit file", e),
    };
    let rel = short_rel(&ctx.cwd, &path);
    let title = format!("Edit {rel}");
    if let Err(e) = ctx.ensure_within_workspace(&path) {
        return ToolExecResult::err("edit", title, e);
    }

    let before_bytes = match fs::read(&path) {
        Ok(b) => b,
        Err(e) => return ToolExecResult::err("edit", title, format!("Cannot read file: {e}")),
    };
    let before_text = match String::from_utf8(before_bytes.clone()) {
        Ok(s) => s,
        Err(_) => return ToolExecResult::err("edit", title, "File is not valid UTF-8"),
    };

    let (updated, match_count) = if before_text.contains(old_text) {
        let count = before_text.matches(old_text).count();
        if count > 1 && !replace_all {
            return ToolExecResult::err(
                "edit",
                title,
                format!("old_text matched {count} locations. Include more context or pass replace_all=true."),
            );
        }
        let next = if replace_all {
            before_text.replace(old_text, new_text)
        } else {
            before_text.replacen(old_text, new_text, 1)
        };
        (next, count)
    } else if let Some(fuzzy) = fuzzy_line_replace(&before_text, old_text, new_text) {
        (fuzzy, 1)
    } else {
        return ToolExecResult::err(
            "edit",
            title,
            "old_text not found in file. Re-read the file with read_file to verify exact lines.",
        );
    };

    let (added, deleted, diff_preview) = compute_diff_stats(&before_text, &updated, &rel);
    let mode = fs::metadata(&path)
        .map(|m| m.permissions().mode() & 0o777)
        .unwrap_or(0o644);
    if let Err(e) = atomic_write(&path, updated.as_bytes(), mode) {
        return ToolExecResult::err("edit", title, format!("Atomic write failed: {e}"));
    }

    let cp_note = match ctx.db.record_checkpoint(
        &ctx.session_id,
        &ctx.message_id,
        &ctx.tool_call_id,
        &path.to_string_lossy(),
        Some(&before_bytes),
        Some(updated.as_bytes()),
        added,
        deleted,
    ) {
        Ok(cp) => format!(" (checkpoint: {})", cp.id),
        Err(_) => String::new(),
    };

    let mut res = ToolExecResult::ok(
        "edit",
        format!("{title} (+{added}/-{deleted})"),
        format!("Edited {rel} ({match_count} replacement(s), +{added}/-{deleted}){cp_note}\n\n{diff_preview}"),
    );
    res.modified_path = Some(path.to_string_lossy().to_string());
    res
}

/// Apply a standard multi-file unified diff patch with full dry-run verification.
pub fn apply_patch(args: &Value, ctx: &ToolContext) -> ToolExecResult {
    let patch_text = match args.get("patch").and_then(Value::as_str) {
        Some(p) if !p.trim().is_empty() => p,
        _ => return ToolExecResult::err("edit", "Apply patch", "patch text is required"),
    };

    let file_patches = match parse_unified_patch(patch_text) {
        Ok(p) if !p.is_empty() => p,
        Ok(_) => return ToolExecResult::err("edit", "Apply patch", "No file hunks found in patch"),
        Err(e) => return ToolExecResult::err("edit", "Apply patch", e),
    };

    // Dry-run validate every file before touching disk
    let mut staged: Vec<(PathBuf, Option<Vec<u8>>, String, u32, u32)> = Vec::new();
    for fp in &file_patches {
        let path = match ctx.resolve_path(&fp.target_path) {
            Ok(p) => p,
            Err(e) => return ToolExecResult::err("edit", "Apply patch", e),
        };
        if let Err(e) = ctx.ensure_within_workspace(&path) {
            return ToolExecResult::err("edit", "Apply patch", e);
        }
        let before_bytes = fs::read(&path).ok();
        let before_text = before_bytes
            .as_deref()
            .and_then(|b| std::str::from_utf8(b).ok())
            .unwrap_or("")
            .to_string();
        let after_text = match apply_hunks_to_text(&before_text, &fp.hunks) {
            Ok(t) => t,
            Err(e) => {
                return ToolExecResult::err(
                    "edit",
                    "Apply patch",
                    format!("Patch failed for '{}': {e} (no files were modified)", fp.target_path),
                );
            }
        };
        let (added, deleted, _) = compute_diff_stats(&before_text, &after_text, &fp.target_path);
        staged.push((path, before_bytes, after_text, added, deleted));
    }

    // Commit staged writes with rollback on I/O failure
    let mut written: Vec<(PathBuf, Option<Vec<u8>>)> = Vec::new();
    let mut summaries = Vec::new();
    for (path, before_bytes, after_text, added, deleted) in staged {
        let mode = fs::metadata(&path)
            .map(|m| m.permissions().mode() & 0o777)
            .unwrap_or(0o644);
        if let Err(e) = atomic_write(&path, after_text.as_bytes(), mode) {
            for (prev_path, prev_bytes) in written.into_iter().rev() {
                if let Some(b) = prev_bytes {
                    let _ = atomic_write(&prev_path, &b, 0o644);
                } else {
                    let _ = fs::remove_file(&prev_path);
                }
            }
            return ToolExecResult::err("edit", "Apply patch", format!("Write failed (rolled back): {e}"));
        }
        let cp_id = ctx
            .db
            .record_checkpoint(
                &ctx.session_id,
                &ctx.message_id,
                &ctx.tool_call_id,
                &path.to_string_lossy(),
                before_bytes.as_deref(),
                Some(after_text.as_bytes()),
                added,
                deleted,
            )
            .map(|c| c.id)
            .unwrap_or_default();
        summaries.push(format!(
            "- {} (+{added}/-{deleted}, checkpoint {cp_id})",
            short_rel(&ctx.cwd, &path)
        ));
        written.push((path, before_bytes));
    }

    let count = summaries.len();
    let mut res = ToolExecResult::ok(
        "edit",
        format!("Patched {count} file(s)"),
        format!("Applied patch cleanly to {count} file(s):\n{}", summaries.join("\n")),
    );
    res.modified_path = written.first().map(|(p, _)| p.to_string_lossy().to_string());
    res
}

pub fn list_dir(args: &Value, ctx: &ToolContext) -> ToolExecResult {
    let raw = args.get("path").and_then(Value::as_str).unwrap_or(".");
    let path = match ctx.resolve_path(raw) {
        Ok(p) => p,
        Err(e) => return ToolExecResult::err("search", "List dir", e),
    };
    let title = format!("List {}", short_rel(&ctx.cwd, &path));
    if let Err(e) = ctx.ensure_within_workspace(&path) {
        return ToolExecResult::err("search", title, e);
    }
    let show_hidden = args.get("show_hidden").and_then(Value::as_bool).unwrap_or(false);
    let offset = args.get("offset").and_then(Value::as_u64).unwrap_or(0) as usize;
    let limit = args.get("limit").and_then(Value::as_u64).unwrap_or(200).clamp(1, 500) as usize;

    let rd = match fs::read_dir(&path) {
        Ok(r) => r,
        Err(e) => return ToolExecResult::err("search", title, format!("Cannot list directory: {e}")),
    };

    let mut items: Vec<(bool, String, u64)> = Vec::new();
    for entry in rd.flatten() {
        let name = entry.file_name().to_string_lossy().to_string();
        if !show_hidden && name.starts_with('.') {
            continue;
        }
        let Ok(meta) = entry.metadata() else {
            continue;
        };
        items.push((meta.is_dir(), name, if meta.is_dir() { 0 } else { meta.len() }));
    }
    items.sort_by(|a, b| {
        b.0.cmp(&a.0)
            .then_with(|| a.1.to_ascii_lowercase().cmp(&b.1.to_ascii_lowercase()))
    });

    let total = items.len();
    let page: Vec<String> = items
        .into_iter()
        .skip(offset)
        .take(limit)
        .map(|(is_dir, name, size)| {
            if is_dir {
                format!("{name}/")
            } else {
                format!("{name}  ({size} B)")
            }
        })
        .collect();

    let next = offset + page.len();
    let footer = if next < total {
        format!("\n[Showing {offset}..{next} of {total} — pass offset={next} for more]")
    } else {
        format!("\n[Total: {total} entries]")
    };
    ToolExecResult::ok("search", title, format!("{}{footer}", page.join("\n")))
}

pub fn find_files(args: &Value, ctx: &ToolContext) -> ToolExecResult {
    let pattern = args.get("pattern").and_then(Value::as_str).unwrap_or("*").trim();
    let base_raw = args.get("path").and_then(Value::as_str).unwrap_or(".");
    let base = match ctx.resolve_path(base_raw) {
        Ok(p) => p,
        Err(e) => return ToolExecResult::err("search", "Find files", e),
    };
    let title = format!("Find {pattern}");
    if let Err(e) = ctx.ensure_within_workspace(&base) {
        return ToolExecResult::err("search", title, e);
    }
    let limit = args.get("limit").and_then(Value::as_u64).unwrap_or(80).clamp(1, 400) as usize;

    let is_glob = pattern.contains('*') || pattern.contains('?') || pattern.contains('[');
    let glob_matcher = if is_glob {
        GlobBuilder::new(pattern)
            .case_insensitive(true)
            .build()
            .ok()
            .map(|g| g.compile_matcher())
    } else {
        None
    };
    let needle = pattern.to_ascii_lowercase();

    let mut matches = Vec::new();
    let walker = WalkBuilder::new(&base)
        .hidden(false)
        .git_ignore(true)
        .git_global(true)
        .max_depth(Some(12))
        .build();

    for entry in walker.flatten() {
        if entry.depth() == 0 {
            continue;
        }
        let p = entry.path();
        if p.components().any(|c| c.as_os_str() == ".git") {
            continue;
        }
        let rel = short_rel(&base, p);
        let name = entry.file_name().to_string_lossy().to_string();
        let hit = if let Some(ref gm) = glob_matcher {
            gm.is_match(&rel) || gm.is_match(&name)
        } else {
            rel.to_ascii_lowercase().contains(&needle)
        };
        if hit {
            let suffix = if entry.file_type().is_some_and(|ft| ft.is_dir()) {
                "/"
            } else {
                ""
            };
            matches.push(format!("{rel}{suffix}"));
            if matches.len() >= limit {
                break;
            }
        }
    }

    if matches.is_empty() {
        ToolExecResult::ok("search", title, "No matching files found.")
    } else {
        ToolExecResult::ok(
            "search",
            format!("{title} ({} hits)", matches.len()),
            matches.join("\n"),
        )
    }
}

pub async fn grep_search(args: &Value, ctx: &ToolContext) -> ToolExecResult {
    let pattern = match args.get("pattern").and_then(Value::as_str) {
        Some(p) if !p.is_empty() => p,
        _ => return ToolExecResult::err("search", "Grep", "pattern is required"),
    };
    let base_raw = args.get("path").and_then(Value::as_str).unwrap_or(".");
    let base = match ctx.resolve_path(base_raw) {
        Ok(p) => p,
        Err(e) => return ToolExecResult::err("search", "Grep", e),
    };
    let title = format!("Grep '{pattern}'");
    if let Err(e) = ctx.ensure_within_workspace(&base) {
        return ToolExecResult::err("search", title, e);
    }
    let glob_filter = args.get("glob").and_then(Value::as_str).map(str::trim).filter(|s| !s.is_empty());
    let case_insensitive = args.get("case_insensitive").and_then(Value::as_bool).unwrap_or(false);
    let limit = args.get("limit").and_then(Value::as_u64).unwrap_or(80).clamp(1, 300) as usize;

    // Fast path: use ripgrep if available
    let mut cmd = Command::new("rg");
    cmd.args(["--line-number", "--no-heading", "--color=never", "--max-filesize", "2M"]);
    if case_insensitive {
        cmd.arg("-i");
    }
    if let Some(g) = glob_filter {
        cmd.args(["--glob", g]);
    }
    cmd.arg("--").arg(pattern).arg(&base);
    if let Ok(Ok(out)) = tokio::time::timeout(std::time::Duration::from_secs(20), cmd.output()).await {
        if out.status.success() || out.status.code() == Some(1) {
            let text = String::from_utf8_lossy(&out.stdout);
            let lines: Vec<String> = text
                .lines()
                .take(limit)
                .map(|l| {
                    let prefix = format!("{}/", ctx.cwd.to_string_lossy().trim_end_matches('/'));
                    l.strip_prefix(&prefix).unwrap_or(l).to_string()
                })
                .collect();
            if lines.is_empty() {
                return ToolExecResult::ok("search", title, "No matches found.");
            }
            let mut body = lines.join("\n");
            if body.len() > MAX_OUTPUT_CHARS {
                body.truncate(MAX_OUTPUT_CHARS);
                body.push_str("\n[Truncated]");
            }
            return ToolExecResult::ok("search", format!("{title} ({} lines)", lines.len()), body);
        }
    }

    // Pure-Rust fallback when rg is not installed
    let re = match RegexBuilder::new(pattern).case_insensitive(case_insensitive).build() {
        Ok(r) => r,
        Err(e) => return ToolExecResult::err("search", title, format!("Invalid regex: {e}")),
    };
    let glob_matcher = glob_filter
        .and_then(|g| GlobBuilder::new(g).case_insensitive(true).build().ok())
        .map(|g| g.compile_matcher());

    let mut hits = Vec::new();
    let walker = WalkBuilder::new(&base).git_ignore(true).max_depth(Some(12)).build();
    for entry in walker.flatten() {
        let p = entry.path();
        if !p.is_file() || p.components().any(|c| c.as_os_str() == ".git") {
            continue;
        }
        if let Some(ref gm) = glob_matcher {
            let rel = short_rel(&base, p);
            let name = p.file_name().and_then(|n| n.to_str()).unwrap_or("");
            if !gm.is_match(&rel) && !gm.is_match(name) {
                continue;
            }
        }
        let Ok(meta) = fs::metadata(p) else { continue };
        if meta.len() > 2 * 1024 * 1024 {
            continue;
        }
        let Ok(bytes) = fs::read(p) else { continue };
        if bytes.iter().take(1024).any(|&b| b == 0) {
            continue;
        }
        let Ok(text) = String::from_utf8(bytes) else { continue };
        let rel = short_rel(&ctx.cwd, p);
        for (i, line) in text.lines().enumerate() {
            if re.is_match(line) {
                hits.push(format!("{rel}:{}:{}", i + 1, line.chars().take(240).collect::<String>()));
                if hits.len() >= limit {
                    break;
                }
            }
        }
        if hits.len() >= limit {
            break;
        }
    }

    if hits.is_empty() {
        ToolExecResult::ok("search", title, "No matches found.")
    } else {
        ToolExecResult::ok("search", format!("{title} ({} lines)", hits.len()), hits.join("\n"))
    }
}

pub fn move_file(args: &Value, ctx: &ToolContext) -> ToolExecResult {
    let from = match ctx.resolve_path(args.get("from").and_then(Value::as_str).unwrap_or("")) {
        Ok(p) => p,
        Err(e) => return ToolExecResult::err("edit", "Move file", e),
    };
    let to = match ctx.resolve_path(args.get("to").and_then(Value::as_str).unwrap_or("")) {
        Ok(p) => p,
        Err(e) => return ToolExecResult::err("edit", "Move file", e),
    };
    let overwrite = args.get("overwrite").and_then(Value::as_bool).unwrap_or(false);
    let title = format!("Move {} -> {}", short_rel(&ctx.cwd, &from), short_rel(&ctx.cwd, &to));
    if let Err(e) = ctx.ensure_within_workspace(&from).and_then(|_| ctx.ensure_within_workspace(&to)) {
        return ToolExecResult::err("edit", title, e);
    }
    if to.exists() && !overwrite {
        return ToolExecResult::err("edit", title, "Destination already exists (pass overwrite=true to replace)");
    }
    if let Some(parent) = to.parent() {
        let _ = fs::create_dir_all(parent);
    }
    if let Err(e) = fs::rename(&from, &to) {
        return ToolExecResult::err("edit", title, format!("Move failed: {e}"));
    }
    let mut res = ToolExecResult::ok("edit", title, format!("Moved {} -> {}", from.display(), to.display()));
    res.modified_path = Some(to.to_string_lossy().to_string());
    res
}

pub fn delete_file(args: &Value, ctx: &ToolContext) -> ToolExecResult {
    let path = match ctx.resolve_path(args.get("path").and_then(Value::as_str).unwrap_or("")) {
        Ok(p) => p,
        Err(e) => return ToolExecResult::err("edit", "Delete file", e),
    };
    let rel = short_rel(&ctx.cwd, &path);
    let title = format!("Delete {rel}");
    if let Err(e) = ctx.ensure_within_workspace(&path) {
        return ToolExecResult::err("edit", title, e);
    }
    let canon = fs::canonicalize(&path).unwrap_or_else(|_| path.clone());
    let ws_canon = fs::canonicalize(&ctx.cwd).unwrap_or_else(|_| ctx.cwd.clone());
    let canon_s = canon.to_string_lossy();
    if canon == ws_canon
        || ws_canon.starts_with(&canon)
        || PROTECTED_DELETE_ROOTS.contains(&canon_s.as_ref())
    {
        return ToolExecResult::err("edit", title, "Refusing to delete workspace root or protected system directory");
    }

    let meta = match fs::symlink_metadata(&path) {
        Ok(m) => m,
        Err(_) => return ToolExecResult::err("edit", title, "File not found"),
    };

    let mut cp_note = String::new();
    if meta.is_file() {
        if let Ok(before) = fs::read(&path) {
            let line_count = String::from_utf8_lossy(&before).lines().count() as u32;
            if let Ok(cp) = ctx.db.record_checkpoint(
                &ctx.session_id,
                &ctx.message_id,
                &ctx.tool_call_id,
                &path.to_string_lossy(),
                Some(&before),
                None,
                0,
                line_count,
            ) {
                cp_note = format!(" (checkpoint: {})", cp.id);
            }
        }
        if let Err(e) = fs::remove_file(&path) {
            return ToolExecResult::err("edit", title, format!("Delete failed: {e}"));
        }
    } else if meta.is_dir() {
        if let Err(e) = fs::remove_dir_all(&path) {
            return ToolExecResult::err("edit", title, format!("Delete folder failed: {e}"));
        }
    } else if let Err(e) = fs::remove_file(&path) {
        return ToolExecResult::err("edit", title, format!("Delete failed: {e}"));
    }

    let mut res = ToolExecResult::ok("edit", title, format!("Deleted {rel}{cp_note}"));
    res.modified_path = Some(path.to_string_lossy().to_string());
    res
}

pub fn file_history(args: &Value, ctx: &ToolContext) -> ToolExecResult {
    let filter = args
        .get("path")
        .and_then(Value::as_str)
        .and_then(|p| ctx.resolve_path(p).ok())
        .map(|p| p.to_string_lossy().to_string());
    let limit = args.get("limit").and_then(Value::as_u64).unwrap_or(30).clamp(1, 100) as usize;
    match ctx.db.list_checkpoints(&ctx.session_id, filter.as_deref(), limit) {
        Ok(list) if list.is_empty() => ToolExecResult::ok("read", "File checkpoints", "No file checkpoints recorded in this session."),
        Ok(list) => {
            let lines: Vec<String> = list
                .iter()
                .map(|c| {
                    let rel = short_rel(&ctx.cwd, Path::new(&c.file_path));
                    let state = if c.existed_before { "modified" } else { "created" };
                    format!("- {} | {} ({state}, +{}/-{})", c.id, rel, c.added_lines, c.deleted_lines)
                })
                .collect();
            ToolExecResult::ok("read", format!("{} checkpoints", list.len()), lines.join("\n"))
        }
        Err(e) => ToolExecResult::err("read", "File checkpoints", e),
    }
}

pub fn file_restore(args: &Value, ctx: &ToolContext) -> ToolExecResult {
    let cp_id = args
        .get("checkpoint_id")
        .and_then(Value::as_str)
        .unwrap_or("")
        .trim();
    if cp_id.is_empty() {
        return ToolExecResult::err("edit", "Restore file", "checkpoint_id is required");
    }
    let target = args.get("target").and_then(Value::as_str).unwrap_or("before");
    let blob = match ctx.db.load_checkpoint(cp_id) {
        Ok(Some(b)) => b,
        Ok(None) => return ToolExecResult::err("edit", "Restore file", format!("Checkpoint '{cp_id}' not found")),
        Err(e) => return ToolExecResult::err("edit", "Restore file", e),
    };
    let path = PathBuf::from(&blob.meta.file_path);
    if let Err(e) = ctx.ensure_within_workspace(&path) {
        return ToolExecResult::err("edit", "Restore file", e);
    }

    let desired = if target == "after" {
        blob.after_bytes.as_deref()
    } else {
        blob.before_bytes.as_deref()
    };

    // Guard against silently clobbering unrecorded outside edits when restoring "before"
    if target == "before" {
        if let (Some(expected_after), Ok(curr)) = (&blob.meta.after_sha256, fs::read(&path)) {
            let cur_sha = sha256_hex(&curr);
            if &cur_sha != expected_after {
                let _ = ctx.db.record_checkpoint(
                    &ctx.session_id,
                    &ctx.message_id,
                    &ctx.tool_call_id,
                    &blob.meta.file_path,
                    Some(&curr),
                    desired,
                    0,
                    0,
                );
            }
        }
    }

    let rel = short_rel(&ctx.cwd, &path);
    match desired {
        Some(bytes) => {
            if let Err(e) = atomic_write(&path, bytes, 0o644) {
                return ToolExecResult::err("edit", format!("Restore {rel}"), format!("Restore failed: {e}"));
            }
            let mut res = ToolExecResult::ok(
                "edit",
                format!("Restored {rel}"),
                format!("Restored {rel} to checkpoint {cp_id} ({target}, {} bytes).", bytes.len()),
            );
            res.modified_path = Some(blob.meta.file_path);
            res
        }
        None => {
            if path.exists() {
                if let Err(e) = fs::remove_file(&path) {
                    return ToolExecResult::err("edit", format!("Revert {rel}"), format!("Remove failed: {e}"));
                }
            }
            let mut res = ToolExecResult::ok(
                "edit",
                format!("Reverted created {rel}"),
                format!("Removed newly created file {rel} (checkpoint {cp_id} had no prior file)."),
            );
            res.modified_path = Some(blob.meta.file_path);
            res
        }
    }
}

pub fn short_rel(cwd: &Path, path: &Path) -> String {
    path.strip_prefix(cwd)
        .map(|p| {
            let s = p.to_string_lossy().to_string();
            if s.is_empty() { ".".to_string() } else { s }
        })
        .unwrap_or_else(|_| path.to_string_lossy().to_string())
}

pub fn compute_diff_stats(before: &str, after: &str, label: &str) -> (u32, u32, String) {
    let diff = TextDiff::from_lines(before, after);
    let mut added = 0u32;
    let mut deleted = 0u32;
    for change in diff.iter_all_changes() {
        match change.tag() {
            ChangeTag::Insert => added = added.saturating_add(1),
            ChangeTag::Delete => deleted = deleted.saturating_add(1),
            ChangeTag::Equal => {}
        }
    }
    let mut udiff = diff
        .unified_diff()
        .context_radius(2)
        .header(&format!("a/{label}"), &format!("b/{label}"))
        .to_string();
    if udiff.len() > 6000 {
        let mut end = 6000;
        while end > 0 && !udiff.is_char_boundary(end) {
            end -= 1;
        }
        udiff.truncate(end);
        udiff.push_str("\n...[diff truncated]");
    }
    (added, deleted, udiff)
}

fn fuzzy_line_replace(haystack: &str, old_text: &str, new_text: &str) -> Option<String> {
    let hay_lines: Vec<&str> = haystack.lines().collect();
    let old_lines: Vec<&str> = old_text.lines().map(str::trim).collect();
    if old_lines.is_empty() || old_lines.len() > hay_lines.len() {
        return None;
    }
    let mut matches = Vec::new();
    for start in 0..=(hay_lines.len() - old_lines.len()) {
        if (0..old_lines.len()).all(|i| hay_lines[start + i].trim() == old_lines[i]) {
            matches.push(start);
        }
    }
    if matches.len() != 1 {
        return None;
    }
    let start = matches[0];
    let mut result_lines: Vec<String> = hay_lines[..start].iter().map(|s| (*s).to_string()).collect();
    for nl in new_text.lines() {
        result_lines.push(nl.to_string());
    }
    for tail in &hay_lines[(start + old_lines.len())..] {
        result_lines.push((*tail).to_string());
    }
    let mut out = result_lines.join("\n");
    if haystack.ends_with('\n') {
        out.push('\n');
    }
    Some(out)
}

#[derive(Debug)]
struct FilePatch {
    target_path: String,
    hunks: Vec<PatchHunk>,
}

#[derive(Debug)]
struct PatchHunk {
    old_start: usize,
    lines: Vec<(char, String)>,
}

fn parse_unified_patch(raw: &str) -> Result<Vec<FilePatch>, String> {
    let mut patches = Vec::new();
    let mut cur_path: Option<String> = None;
    let mut cur_hunks: Vec<PatchHunk> = Vec::new();
    let mut cur_hunk: Option<PatchHunk> = None;

    for line in raw.lines() {
        if line.starts_with("--- ") {
            if let Some(h) = cur_hunk.take() {
                cur_hunks.push(h);
            }
            if let Some(p) = cur_path.take() {
                if !cur_hunks.is_empty() {
                    patches.push(FilePatch {
                        target_path: p,
                        hunks: std::mem::take(&mut cur_hunks),
                    });
                }
            }
            continue;
        }
        if let Some(rest) = line.strip_prefix("+++ ") {
            let clean = rest
                .split('\t')
                .next()
                .unwrap_or(rest)
                .trim()
                .strip_prefix("b/")
                .unwrap_or(rest.trim())
                .to_string();
            cur_path = Some(clean);
            continue;
        }
        if line.starts_with("@@ ") {
            if let Some(h) = cur_hunk.take() {
                cur_hunks.push(h);
            }
            let old_start = parse_hunk_old_start(line)
                .ok_or_else(|| format!("Invalid hunk header: {line}"))?;
            cur_hunk = Some(PatchHunk {
                old_start,
                lines: Vec::new(),
            });
            continue;
        }
        if let Some(ref mut hunk) = cur_hunk {
            if line == "\\ No newline at end of file" {
                continue;
            }
            if let Some(first) = line.chars().next() {
                if matches!(first, ' ' | '+' | '-') {
                    hunk.lines.push((first, line[1..].to_string()));
                }
            }
        }
    }

    if let Some(h) = cur_hunk.take() {
        cur_hunks.push(h);
    }
    if let Some(p) = cur_path.take() {
        if !cur_hunks.is_empty() {
            patches.push(FilePatch {
                target_path: p,
                hunks: cur_hunks,
            });
        }
    }
    Ok(patches)
}

fn parse_hunk_old_start(header: &str) -> Option<usize> {
    let minus_part = header.split_whitespace().find(|t| t.starts_with('-'))?;
    let num = minus_part.trim_start_matches('-').split(',').next()?;
    num.parse::<usize>().ok()
}

fn apply_hunks_to_text(original: &str, hunks: &[PatchHunk]) -> Result<String, String> {
    let mut lines: Vec<String> = original.lines().map(str::to_string).collect();
    let had_trailing_nl = original.ends_with('\n') || original.is_empty();
    let mut offset: isize = 0;

    for (h_idx, hunk) in hunks.iter().enumerate() {
        let expected_old: Vec<&str> = hunk
            .lines
            .iter()
            .filter(|(tag, _)| *tag == ' ' || *tag == '-')
            .map(|(_, s)| s.as_str())
            .collect();
        let replacement: Vec<String> = hunk
            .lines
            .iter()
            .filter(|(tag, _)| *tag == ' ' || *tag == '+')
            .map(|(_, s)| s.clone())
            .collect();

        let ideal = if hunk.old_start == 0 {
            0usize
        } else {
            ((hunk.old_start as isize - 1) + offset).max(0) as usize
        };

        let pos = find_hunk_position(&lines, &expected_old, ideal)
            .ok_or_else(|| format!("Hunk #{} context did not match near line {}", h_idx + 1, hunk.old_start))?;

        lines.splice(pos..(pos + expected_old.len()), replacement.iter().cloned());
        offset += replacement.len() as isize - expected_old.len() as isize;
    }

    let mut out = lines.join("\n");
    if had_trailing_nl && !out.is_empty() {
        out.push('\n');
    }
    Ok(out)
}

fn find_hunk_position(lines: &[String], expected: &[&str], ideal: usize) -> Option<usize> {
    if expected.is_empty() {
        return Some(ideal.min(lines.len()));
    }
    if expected.len() > lines.len() {
        return None;
    }
    let check_exact = |pos: usize| {
        pos + expected.len() <= lines.len()
            && (0..expected.len()).all(|i| lines[pos + i] == expected[i])
    };
    if check_exact(ideal) {
        return Some(ideal);
    }
    for delta in 1..=40usize {
        if let Some(p) = ideal.checked_sub(delta) {
            if check_exact(p) {
                return Some(p);
            }
        }
        if check_exact(ideal + delta) {
            return Some(ideal + delta);
        }
    }
    // Fallback: search whole file if unique
    let mut hits = Vec::new();
    for pos in 0..=(lines.len() - expected.len()) {
        if check_exact(pos) {
            hits.push(pos);
        }
    }
    if hits.len() == 1 {
        Some(hits[0])
    } else {
        None
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn unified_patch_applies_multiple_hunks_cleanly() {
        let orig = "line1\nline2\nline3\nline4\nline5\n";
        let patch = "\
--- a/demo.txt
+++ b/demo.txt
@@ -1,3 +1,3 @@
 line1
-line2
+line2_edited
 line3
@@ -4,2 +4,3 @@
 line4
 line5
+line6
";
        let parsed = parse_unified_patch(patch).unwrap();
        assert_eq!(parsed.len(), 1);
        let next = apply_hunks_to_text(orig, &parsed[0].hunks).unwrap();
        assert_eq!(next, "line1\nline2_edited\nline3\nline4\nline5\nline6\n");
    }
}
