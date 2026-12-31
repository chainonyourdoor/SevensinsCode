use crate::config::{atomic_write, DaemonPaths};
use serde::{Deserialize, Serialize};
use serde_json::{json, Value};
use std::collections::BTreeMap;
use std::fs;
use std::path::Path;

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct McpServerItem {
    pub name: String,
    pub transport: String,
    #[serde(default)]
    pub target: String,
    #[serde(default)]
    pub command: String,
    #[serde(default)]
    pub args: Vec<String>,
    #[serde(default)]
    pub url: String,
    #[serde(default = "default_true")]
    pub enabled: bool,
}

fn default_true() -> bool {
    true
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct SkillItem {
    pub name: String,
    pub description: String,
    pub source: String,
    pub path: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct EcosystemOverview {
    pub mcp_config_path: String,
    pub mcp_writable: bool,
    pub mcp_servers: Vec<McpServerItem>,
    pub skills: Vec<SkillItem>,
}

#[derive(Debug, Clone, Deserialize)]
pub struct UpsertMcpRequest {
    pub name: String,
    #[serde(default = "default_stdio")]
    pub transport: String,
    #[serde(default)]
    pub command: String,
    #[serde(default)]
    pub args: Vec<String>,
    #[serde(default)]
    pub url: String,
    #[serde(default = "default_true")]
    pub enabled: bool,
}

fn default_stdio() -> String {
    "stdio".to_string()
}

pub fn build_ecosystem_overview(paths: &DaemonPaths, workspace_cwd: Option<&Path>) -> EcosystemOverview {
    let mcp_path = paths.native_mcp_config_file();
    let mcp_servers = load_mcp_servers(&mcp_path);
    let skills = discover_skills(paths, workspace_cwd);
    EcosystemOverview {
        mcp_config_path: mcp_path.to_string_lossy().to_string(),
        mcp_writable: true,
        mcp_servers,
        skills,
    }
}

fn load_mcp_servers(path: &Path) -> Vec<McpServerItem> {
    let Ok(raw) = fs::read_to_string(path) else {
        return Vec::new();
    };
    let Ok(val) = serde_json::from_str::<Value>(&raw) else {
        return Vec::new();
    };
    let Some(map) = val.get("mcpServers").and_then(Value::as_object) else {
        return Vec::new();
    };
    let mut out = Vec::new();
    for (name, spec) in map {
        let command = spec.get("command").and_then(Value::as_str).unwrap_or("").to_string();
        let args: Vec<String> = spec
            .get("args")
            .and_then(Value::as_array)
            .map(|a| a.iter().filter_map(Value::as_str).map(String::from).collect())
            .unwrap_or_default();
        let url = spec
            .get("url")
            .or_else(|| spec.get("serverUrl"))
            .and_then(Value::as_str)
            .unwrap_or("")
            .to_string();
        let enabled = !spec.get("disabled").and_then(Value::as_bool).unwrap_or(false);
        let transport = if !url.is_empty() { "http" } else { "stdio" }.to_string();
        let target = if !url.is_empty() {
            url.clone()
        } else if args.is_empty() {
            command.clone()
        } else {
            format!("{command} {}", args.join(" "))
        };
        out.push(McpServerItem {
            name: name.clone(),
            transport,
            target,
            command,
            args,
            url,
            enabled,
        });
    }
    out.sort_by(|a, b| a.name.cmp(&b.name));
    out
}

pub fn upsert_mcp_server(paths: &DaemonPaths, req: UpsertMcpRequest) -> Result<(), String> {
    let name = req.name.trim();
    if name.is_empty() {
        return Err("MCP server name is required".to_string());
    }
    paths.ensure_dirs()?;
    let path = paths.native_mcp_config_file();
    let mut root = fs::read_to_string(&path)
        .ok()
        .and_then(|s| serde_json::from_str::<Value>(&s).ok())
        .unwrap_or_else(|| json!({ "mcpServers": {} }));
    if !root.get("mcpServers").is_some_and(Value::is_object) {
        root["mcpServers"] = json!({});
    }
    let entry = if req.transport.eq_ignore_ascii_case("http") || !req.url.trim().is_empty() {
        json!({
            "url": req.url.trim(),
            "disabled": !req.enabled
        })
    } else {
        json!({
            "command": req.command.trim(),
            "args": req.args,
            "disabled": !req.enabled
        })
    };
    root["mcpServers"][name] = entry;
    let body = serde_json::to_string_pretty(&root).map_err(|e| e.to_string())?;
    atomic_write(&path, body.as_bytes(), 0o600)
        .map_err(|e| format!("Failed saving MCP config: {e}"))?;
    sync_mcp_to_external_backends(paths);
    Ok(())
}

pub fn delete_mcp_server(paths: &DaemonPaths, name: &str) -> Result<(), String> {
    let path = paths.native_mcp_config_file();
    let Ok(raw) = fs::read_to_string(&path) else {
        return Ok(());
    };
    let mut root = serde_json::from_str::<Value>(&raw).unwrap_or_else(|_| json!({ "mcpServers": {} }));
    if let Some(map) = root.get_mut("mcpServers").and_then(Value::as_object_mut) {
        map.remove(name.trim());
    }
    let body = serde_json::to_string_pretty(&root).map_err(|e| e.to_string())?;
    atomic_write(&path, body.as_bytes(), 0o600)
        .map_err(|e| format!("Failed saving MCP config: {e}"))?;
    sync_mcp_to_external_backends(paths);
    Ok(())
}

/// Converts SevensinsCode's enabled MCP servers into ACP `mcpServers` array format
/// so `agy acp` sessions inherit the exact same MCP servers as Custom Providers.
pub fn acp_mcp_servers_json(paths: &DaemonPaths) -> Value {
    let servers = load_mcp_servers(&paths.native_mcp_config_file());
    let arr: Vec<Value> = servers
        .into_iter()
        .filter(|s| s.enabled)
        .map(|s| {
            if s.transport == "http" && !s.url.is_empty() {
                json!({
                    "name": s.name,
                    "type": "http",
                    "url": s.url,
                    "headers": []
                })
            } else {
                json!({
                    "name": s.name,
                    "command": s.command,
                    "args": s.args,
                    "env": []
                })
            }
        })
        .collect();
    Value::Array(arr)
}

/// Best-effort sync of enabled SevensinsCode MCP servers into OpenCode's opencode.json
/// so OpenCode Infinite turns share the same MCP servers.
pub fn sync_mcp_to_external_backends(paths: &DaemonPaths) {
    let oc_cfg = paths.home_dir.join(".config").join("opencode").join("opencode.json");
    if !oc_cfg.is_file() {
        return;
    }
    let Ok(raw) = fs::read_to_string(&oc_cfg) else {
        return;
    };
    let Ok(mut doc) = serde_json::from_str::<Value>(&raw) else {
        return;
    };
    let servers = load_mcp_servers(&paths.native_mcp_config_file());
    let mut mcp_map = serde_json::Map::new();
    for s in servers.into_iter().filter(|s| s.enabled) {
        if s.transport == "http" && !s.url.is_empty() {
            mcp_map.insert(
                s.name,
                json!({
                    "type": "remote",
                    "url": s.url,
                    "enabled": true
                }),
            );
        } else if !s.command.is_empty() {
            let mut cmd_vec = vec![s.command];
            cmd_vec.extend(s.args);
            mcp_map.insert(
                s.name,
                json!({
                    "type": "local",
                    "command": cmd_vec,
                    "enabled": true
                }),
            );
        }
    }
    doc["mcp"] = Value::Object(mcp_map);
    if let Ok(pretty) = serde_json::to_string_pretty(&doc) {
        let _ = atomic_write(&oc_cfg, pretty.as_bytes(), 0o600);
    }
}

fn discover_skills(paths: &DaemonPaths, workspace_cwd: Option<&Path>) -> Vec<SkillItem> {
    let mut found: BTreeMap<String, SkillItem> = BTreeMap::new();
    for sk in crate::profiles::list_active_profile_skill_items(paths) {
        found.insert(sk.name.clone(), sk);
    }
    let mut dirs = vec![
        ("user", paths.user_config_dir().join("skills")),
        ("claude", paths.claude_dir().join("skills")),
    ];
    if let Some(ws) = workspace_cwd {
        dirs.push(("workspace", ws.join(".sevensinscode").join("skills")));
        dirs.push(("workspace", ws.join(".sevensins").join("skills")));
        dirs.push(("workspace", ws.join(".claude").join("skills")));
    }

    for (source, root) in dirs {
        if !root.is_dir() {
            continue;
        }
        let Ok(entries) = fs::read_dir(&root) else {
            continue;
        };
        for entry in entries.flatten() {
            let p = entry.path();
            let skill_file = if p.is_dir() {
                let candidate = p.join("SKILL.md");
                if candidate.is_file() {
                    candidate
                } else {
                    continue;
                }
            } else if p.extension().and_then(|e| e.to_str()) == Some("md") {
                p
            } else {
                continue;
            };
            let fallback_name = entry.file_name().to_string_lossy().trim_end_matches(".md").to_string();
            let (name, desc) = parse_skill_frontmatter(&skill_file, &fallback_name);
            found.insert(
                name.clone(),
                SkillItem {
                    name,
                    description: desc,
                    source: source.to_string(),
                    path: skill_file.to_string_lossy().to_string(),
                },
            );
        }
    }
    found.into_values().collect()
}

fn parse_skill_frontmatter(path: &Path, fallback_name: &str) -> (String, String) {
    let Ok(text) = fs::read_to_string(path) else {
        return (fallback_name.to_string(), String::new());
    };
    let mut name = fallback_name.to_string();
    let mut desc = String::new();
    if let Some(rest) = text.strip_prefix("---") {
        if let Some((fm, _)) = rest.split_once("\n---") {
            for line in fm.lines() {
                if let Some(v) = line.strip_prefix("name:") {
                    let clean = v.trim().trim_matches('"').trim_matches('\'');
                    if !clean.is_empty() {
                        name = clean.to_string();
                    }
                } else if let Some(v) = line.strip_prefix("description:") {
                    desc = v.trim().trim_matches('"').trim_matches('\'').to_string();
                }
            }
        }
    }
    if desc.is_empty() {
        desc = text
            .lines()
            .find(|l| !l.trim().is_empty() && !l.trim().starts_with("---") && !l.trim().starts_with('#'))
            .unwrap_or("")
            .trim()
            .chars()
            .take(140)
            .collect();
    }
    (name, desc)
}
