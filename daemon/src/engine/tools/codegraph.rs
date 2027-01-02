//! Multi-language Repo Map and CodeGraph symbol/reference/impact analyzer.
//!
//! Pure-Rust `.gitignore`-aware indexer supporting Rust, Kotlin, Java, TS/JS,
//! Python, Go, and C/C++ with zero native compilation overhead.

use super::{ToolContext, ToolExecResult};
use crate::engine::tools::fs::short_rel;
use ignore::WalkBuilder;
use regex::Regex;
use serde_json::Value;
use std::collections::{BTreeMap, HashMap, HashSet};
use std::fs;
use std::path::{Path, PathBuf};
use std::sync::{Mutex, OnceLock};
use std::time::{Duration, Instant};

const REPO_MAP_CACHE_TTL: Duration = Duration::from_secs(45);

fn repo_map_cache() -> &'static Mutex<HashMap<(PathBuf, PathBuf, usize), (Instant, String)>> {
    static CACHE: OnceLock<Mutex<HashMap<(PathBuf, PathBuf, usize), (Instant, String)>>> =
        OnceLock::new();
    CACHE.get_or_init(|| Mutex::new(HashMap::new()))
}

#[derive(Debug, Clone)]
pub struct SymbolDef {
    pub file: String,
    pub line: usize,
    pub kind: &'static str,
    pub name: String,
    pub signature: String,
}

const MAX_INDEXED_FILES: usize = 600;
const MAX_FILE_BYTES: u64 = 512 * 1024;

pub fn code_graph_tool(args: &Value, ctx: &ToolContext) -> ToolExecResult {
    let action = args
        .get("action")
        .and_then(Value::as_str)
        .unwrap_or("repo_map");
    let scope_path = match args
        .get("path")
        .and_then(Value::as_str)
        .map(str::trim)
        .filter(|s| !s.is_empty())
    {
        Some(raw) => match ctx.resolve_path(raw) {
            Ok(p) => {
                if let Err(e) = ctx.ensure_within_workspace(&p) {
                    return ToolExecResult::err("search", format!("CodeGraph {action}"), e);
                }
                p
            }
            Err(e) => return ToolExecResult::err("search", format!("CodeGraph {action}"), e),
        },
        None => ctx.cwd.clone(),
    };

    match action {
        "repo_map" => {
            let max_chars = args
                .get("max_chars")
                .and_then(Value::as_u64)
                .unwrap_or(8000)
                .clamp(1000, 24_000) as usize;
            let map = build_repo_map(&scope_path, &ctx.cwd, max_chars);
            if map.is_empty() {
                ToolExecResult::ok("search", "Repo map", "No supported source files indexed.")
            } else {
                ToolExecResult::ok("search", "Repo map", map)
            }
        }
        "find_symbol" => {
            let query = args
                .get("symbol")
                .and_then(Value::as_str)
                .unwrap_or("")
                .trim();
            if query.is_empty() {
                return ToolExecResult::err("search", "Find symbol", "symbol is required");
            }
            let syms = index_workspace_symbols(&scope_path, &ctx.cwd);
            let q_lower = query.to_ascii_lowercase();
            let hits: Vec<String> = syms
                .into_iter()
                .filter(|s| s.name.to_ascii_lowercase().contains(&q_lower))
                .take(60)
                .map(|s| format!("{}:{} [{}] {}", s.file, s.line, s.kind, s.signature))
                .collect();
            if hits.is_empty() {
                ToolExecResult::ok(
                    "search",
                    format!("Symbol '{query}'"),
                    format!("No symbol definitions matching '{query}'."),
                )
            } else {
                ToolExecResult::ok(
                    "search",
                    format!("Symbol '{query}' ({} hits)", hits.len()),
                    hits.join("\n"),
                )
            }
        }
        "find_references" => {
            let symbol = args
                .get("symbol")
                .and_then(Value::as_str)
                .unwrap_or("")
                .trim();
            if symbol.is_empty() {
                return ToolExecResult::err("search", "Find references", "symbol is required");
            }
            let limit = args.get("limit").and_then(Value::as_u64).unwrap_or(80).clamp(1, 200) as usize;
            let hits = find_symbol_references(&scope_path, &ctx.cwd, symbol, limit);
            if hits.is_empty() {
                ToolExecResult::ok(
                    "search",
                    format!("Refs '{symbol}'"),
                    format!("No references found for '{symbol}'."),
                )
            } else {
                ToolExecResult::ok(
                    "search",
                    format!("Refs '{symbol}' ({} hits)", hits.len()),
                    hits.join("\n"),
                )
            }
        }
        "impact" => {
            let target_raw = args
                .get("file")
                .or_else(|| args.get("path"))
                .and_then(Value::as_str)
                .unwrap_or("")
                .trim();
            if target_raw.is_empty() {
                return ToolExecResult::err("search", "Impact analysis", "file path is required");
            }
            let target = match ctx.resolve_path(target_raw) {
                Ok(p) => p,
                Err(e) => return ToolExecResult::err("search", "Impact analysis", e),
            };
            if !target.is_file() {
                return ToolExecResult::err("search", "Impact analysis", "Target file does not exist");
            }
            let rel_target = short_rel(&ctx.cwd, &target);
            let syms = extract_file_symbols(&target, &rel_target);
            if syms.is_empty() {
                return ToolExecResult::ok(
                    "search",
                    format!("Impact {rel_target}"),
                    format!("No indexed symbols found in {rel_target}."),
                );
            }
            let sym_names: Vec<String> = syms
                .iter()
                .map(|s| s.name.clone())
                .filter(|n| n.len() >= 3)
                .collect::<HashSet<_>>()
                .into_iter()
                .take(30)
                .collect();

            let mut affected_files: BTreeMap<String, Vec<String>> = BTreeMap::new();
            let mut affected_tests: Vec<String> = Vec::new();
            for sym in &sym_names {
                for r in find_symbol_references(&ctx.cwd, &ctx.cwd, sym, 40) {
                    if let Some((f, _)) = r.split_once(':') {
                        if f == rel_target {
                            continue;
                        }
                        let entry = affected_files.entry(f.to_string()).or_default();
                        if !entry.contains(sym) {
                            entry.push(sym.clone());
                        }
                    }
                }
            }
            for f in affected_files.keys() {
                let lower = f.to_ascii_lowercase();
                if lower.contains("test") || lower.contains("spec") {
                    affected_tests.push(f.clone());
                }
            }

            let mut out = format!(
                "Impact analysis for `{rel_target}` ({} symbols indexed):\n",
                syms.len()
            );
            if affected_files.is_empty() {
                out.push_str("- No external references detected in workspace.\n");
            } else {
                out.push_str(&format!("\nAffected files ({}):\n", affected_files.len()));
                for (f, used) in affected_files.iter().take(40) {
                    out.push_str(&format!("- `{f}` (uses: {})\n", used.join(", ")));
                }
            }
            if !affected_tests.is_empty() {
                out.push_str(&format!("\nAffected test files ({}):\n", affected_tests.len()));
                for t in affected_tests.iter().take(20) {
                    out.push_str(&format!("- `{t}`\n"));
                }
            }
            ToolExecResult::ok(
                "search",
                format!("Impact {rel_target} ({} files)", affected_files.len()),
                out,
            )
        }
        other => ToolExecResult::err(
            "search",
            "CodeGraph",
            format!("Unsupported code_graph action: {other}"),
        ),
    }
}

/// Build an Aider-style compact Repo Map for system prompt injection or inspection.
/// Cached briefly per `(scan_root, workspace_root, max_chars)` to avoid walking the repository
/// on every turn/iteration while still staying fresh across edits.
pub fn build_repo_map(scan_root: &Path, workspace_root: &Path, max_chars: usize) -> String {
    let key = (scan_root.to_path_buf(), workspace_root.to_path_buf(), max_chars);
    if let Ok(cache) = repo_map_cache().lock() {
        if let Some((built_at, cached)) = cache.get(&key) {
            if built_at.elapsed() < REPO_MAP_CACHE_TTL {
                return cached.clone();
            }
        }
    }

    let syms = index_workspace_symbols(scan_root, workspace_root);
    let mut by_file: BTreeMap<String, Vec<SymbolDef>> = BTreeMap::new();
    for s in syms {
        by_file.entry(s.file.clone()).or_default().push(s);
    }

    let mut out = String::new();
    for (file, list) in by_file {
        let mut block = format!("{file}:\n");
        for sym in list.iter().take(18) {
            block.push_str(&format!("  L{}: [{}] {}\n", sym.line, sym.kind, sym.name));
        }
        if list.len() > 18 {
            block.push_str(&format!("  ... (+{} more symbols)\n", list.len() - 18));
        }
        if out.len() + block.len() > max_chars {
            out.push_str("...[repo map truncated]\n");
            break;
        }
        out.push_str(&block);
    }

    if let Ok(mut cache) = repo_map_cache().lock() {
        if cache.len() >= 16 {
            cache.retain(|_, (t, _)| t.elapsed() < REPO_MAP_CACHE_TTL);
            if cache.len() >= 16 {
                cache.clear();
            }
        }
        cache.insert(key, (Instant::now(), out.clone()));
    }
    out
}

pub fn index_workspace_symbols(scan_root: &Path, workspace_root: &Path) -> Vec<SymbolDef> {
    let mut all = Vec::new();
    let mut files = collect_source_files(scan_root);
    files.sort();
    for path in files.into_iter().take(MAX_INDEXED_FILES) {
        let rel = short_rel(workspace_root, &path);
        all.extend(extract_file_symbols(&path, &rel));
    }
    all
}

fn collect_source_files(root: &Path) -> Vec<PathBuf> {
    if root.is_file() {
        return vec![root.to_path_buf()];
    }
    let mut files = Vec::new();
    let walker = WalkBuilder::new(root)
        .git_ignore(true)
        .git_global(true)
        .max_depth(Some(10))
        .build();

    for entry in walker.flatten() {
        let p = entry.path();
        if !p.is_file() {
            continue;
        }
        if p.components().any(|c| {
            matches!(
                c.as_os_str().to_str(),
                Some(".git" | "target" | "build" | "node_modules" | ".gradle" | "dist" | "__pycache__" | ".venv")
            )
        }) {
            continue;
        }
        if !is_supported_source(p) {
            continue;
        }
        if fs::metadata(p).is_ok_and(|m| m.len() <= MAX_FILE_BYTES) {
            files.push(p.to_path_buf());
        }
    }
    files
}

fn is_supported_source(path: &Path) -> bool {
    matches!(
        path.extension().and_then(|e| e.to_str()).unwrap_or(""),
        "rs" | "kt" | "kts" | "java" | "ts" | "tsx" | "js" | "jsx" | "py" | "go" | "c" | "h" | "cpp" | "hpp"
    )
}

fn extract_file_symbols(path: &Path, rel: &str) -> Vec<SymbolDef> {
    let ext = path.extension().and_then(|e| e.to_str()).unwrap_or("");
    let Ok(text) = fs::read_to_string(path) else {
        return Vec::new();
    };
    let mut out = Vec::new();
    for (idx, raw_line) in text.lines().enumerate() {
        let line = raw_line.trim();
        if line.is_empty() || line.starts_with("//") || line.starts_with('#') || line.starts_with('*') {
            continue;
        }
        if let Some((kind, name)) = match_symbol_line(ext, line) {
            out.push(SymbolDef {
                file: rel.to_string(),
                line: idx + 1,
                kind,
                name,
                signature: line.chars().take(120).collect(),
            });
        }
    }
    out
}

fn match_symbol_line(ext: &str, line: &str) -> Option<(&'static str, String)> {
    let extract_ident = |rest: &str| -> Option<String> {
        let clean = rest.trim_start_matches(|c: char| !c.is_ascii_alphabetic() && c != '_');
        let ident: String = clean
            .chars()
            .take_while(|c| c.is_ascii_alphanumeric() || *c == '_')
            .collect();
        if ident.len() >= 2 {
            Some(ident)
        } else {
            None
        }
    };

    match ext {
        "rs" => {
            let s = strip_rust_vis(line);
            for (kw, kind) in [
                ("async fn ", "fn"),
                ("fn ", "fn"),
                ("struct ", "struct"),
                ("enum ", "enum"),
                ("trait ", "trait"),
                ("type ", "type"),
                ("mod ", "mod"),
            ] {
                if let Some(rest) = s.strip_prefix(kw) {
                    return extract_ident(rest).map(|n| (kind, n));
                }
            }
            None
        }
        "kt" | "kts" | "java" => {
            let tokens: Vec<&str> = line.split_whitespace().collect();
            for (i, tok) in tokens.iter().enumerate() {
                let kind = match *tok {
                    "class" => Some("class"),
                    "interface" => Some("interface"),
                    "object" => Some("object"),
                    "enum" => Some("enum"),
                    "fun" => Some("fn"),
                    _ => None,
                };
                if let Some(k) = kind {
                    if let Some(next) = tokens.get(i + 1) {
                        // Skip Kotlin generic parameter before function name, e.g. `fun <T> foo`
                        let cand = if next.starts_with('<') {
                            tokens.get(i + 2).copied().unwrap_or("")
                        } else {
                            *next
                        };
                        // Handle receiver extensions like `fun Foo.bar(` -> take `bar`
                        let target = cand.split('.').last().unwrap_or(cand);
                        return extract_ident(target).map(|n| (k, n));
                    }
                }
            }
            None
        }
        "py" => {
            if let Some(rest) = line.strip_prefix("def ").or_else(|| line.strip_prefix("async def ")) {
                extract_ident(rest).map(|n| ("fn", n))
            } else if let Some(rest) = line.strip_prefix("class ") {
                extract_ident(rest).map(|n| ("class", n))
            } else {
                None
            }
        }
        "ts" | "tsx" | "js" | "jsx" => {
            let s = line
                .strip_prefix("export default ")
                .or_else(|| line.strip_prefix("export "))
                .unwrap_or(line);
            for (kw, kind) in [
                ("async function ", "fn"),
                ("function ", "fn"),
                ("class ", "class"),
                ("interface ", "interface"),
                ("type ", "type"),
                ("enum ", "enum"),
            ] {
                if let Some(rest) = s.strip_prefix(kw) {
                    return extract_ident(rest).map(|n| (kind, n));
                }
            }
            None
        }
        "go" => {
            if let Some(rest) = line.strip_prefix("func ") {
                let target = if rest.starts_with('(') {
                    rest.split_once(')').map(|(_, r)| r.trim()).unwrap_or(rest)
                } else {
                    rest
                };
                extract_ident(target).map(|n| ("fn", n))
            } else if let Some(rest) = line.strip_prefix("type ") {
                extract_ident(rest).map(|n| ("type", n))
            } else {
                None
            }
        }
        "c" | "h" | "cpp" | "hpp" => {
            for (kw, kind) in [("struct ", "struct"), ("class ", "class"), ("enum ", "enum")] {
                if let Some(rest) = line.strip_prefix(kw) {
                    return extract_ident(rest).map(|n| (kind, n));
                }
            }
            None
        }
        _ => None,
    }
}

fn strip_rust_vis(line: &str) -> &str {
    let mut s = line;
    if let Some(rest) = s.strip_prefix("pub(") {
        if let Some((_, after)) = rest.split_once(')') {
            s = after.trim_start();
        }
    } else if let Some(rest) = s.strip_prefix("pub ") {
        s = rest.trim_start();
    }
    if let Some(rest) = s.strip_prefix("unsafe ") {
        s = rest.trim_start();
    }
    s
}

fn find_symbol_references(
    scan_root: &Path,
    workspace_root: &Path,
    symbol: &str,
    limit: usize,
) -> Vec<String> {
    let pat = format!(r"\b{}\b", regex::escape(symbol));
    let Ok(re) = Regex::new(&pat) else {
        return Vec::new();
    };
    let mut hits = Vec::new();
    for path in collect_source_files(scan_root).into_iter().take(MAX_INDEXED_FILES) {
        let Ok(text) = fs::read_to_string(&path) else {
            continue;
        };
        let rel = short_rel(workspace_root, &path);
        for (i, line) in text.lines().enumerate() {
            if re.is_match(line) {
                hits.push(format!("{rel}:{}: {}", i + 1, line.trim().chars().take(160).collect::<String>()));
                if hits.len() >= limit {
                    return hits;
                }
            }
        }
    }
    hits
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn indexes_rust_and_kotlin_symbols_and_builds_repo_map() {
        let dir = std::env::temp_dir().join(format!("sevensins-cg-{}", uuid::Uuid::new_v4()));
        fs::create_dir_all(&dir).unwrap();
        fs::write(
            dir.join("lib.rs"),
            "pub struct AlphaEngine {}\npub async fn run_alpha() {}\n",
        )
        .unwrap();
        fs::write(
            dir.join("App.kt"),
            "class BetaScreen {\n    fun renderAlpha() { run_alpha() }\n}\n",
        )
        .unwrap();

        let map = build_repo_map(&dir, &dir, 4000);
        assert!(map.contains("lib.rs:"));
        assert!(map.contains("AlphaEngine"));
        assert!(map.contains("run_alpha"));
        assert!(map.contains("BetaScreen"));
        assert!(map.contains("renderAlpha"));

        let refs = find_symbol_references(&dir, &dir, "run_alpha", 20);
        assert_eq!(refs.len(), 2);

        let _ = fs::remove_dir_all(dir);
    }
}
