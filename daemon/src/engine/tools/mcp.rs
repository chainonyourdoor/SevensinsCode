//! Native Model Context Protocol (MCP) client for Sevensins Native Engine.
//!
//! Connects to configured stdio and HTTP/Streamable-HTTP MCP servers, discovers
//! their tool schemas, exposes them as `mcp__<server>__<tool>` in the native
//! tool registry, and executes `tools/call` requests with clean timeouts.

use crate::config::DaemonPaths;
use crate::engine::llm::LlmToolDef;
use crate::engine::tools::ToolExecResult;
use reqwest::Client;
use serde::{Deserialize, Serialize};
use serde_json::{json, Value};
use std::collections::{BTreeMap, HashMap};
use std::fs;
use std::path::Path;
use std::process::Stdio;
use std::sync::atomic::{AtomicU64, Ordering};
use std::sync::Arc;
use std::time::Duration;
use tokio::io::{AsyncBufReadExt, AsyncWriteExt, BufReader};
use tokio::process::{Child, ChildStdin, ChildStdout, Command};
use tokio::sync::Mutex;

#[derive(Debug, Clone)]
pub struct McpServerSpec {
    pub name: String,
    pub url: String,
    pub command: String,
    pub args: Vec<String>,
    pub env: BTreeMap<String, String>,
    pub enabled: bool,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct DiscoveredMcpTool {
    pub qualified_name: String,
    pub server_name: String,
    pub tool_name: String,
    pub description: String,
    pub input_schema: Value,
}

struct StdioConn {
    _child: Child,
    stdin: ChildStdin,
    stdout: BufReader<ChildStdout>,
}

struct HttpConn {
    url: String,
    session_id: Option<String>,
}

enum McpTransport {
    Stdio(StdioConn),
    Http(HttpConn),
}

struct ConnectedServer {
    transport: Mutex<McpTransport>,
    tools: Vec<DiscoveredMcpTool>,
}

pub struct McpHub {
    paths: DaemonPaths,
    http: Client,
    seq: AtomicU64,
    servers: Mutex<HashMap<String, Arc<ConnectedServer>>>,
    last_errors: Mutex<BTreeMap<String, String>>,
    initialized: Mutex<bool>,
}

impl McpHub {
    pub fn new(paths: DaemonPaths, http: Client) -> Self {
        Self {
            paths,
            http,
            seq: AtomicU64::new(1),
            servers: Mutex::new(HashMap::new()),
            last_errors: Mutex::new(BTreeMap::new()),
            initialized: Mutex::new(false),
        }
    }

    pub async fn ensure_loaded(&self, cwd: Option<&Path>) {
        let already = *self.initialized.lock().await;
        if !already {
            self.reload(cwd).await;
        }
    }

    pub async fn reload(&self, cwd: Option<&Path>) {
        self.servers.lock().await.clear();
        self.last_errors.lock().await.clear();
        let specs = load_mcp_specs(&self.paths, cwd);
        for spec in specs.into_iter().filter(|s| s.enabled) {
            match self.connect_server(&spec).await {
                Ok(conn) => {
                    self.servers
                        .lock()
                        .await
                        .insert(spec.name.clone(), Arc::new(conn));
                }
                Err(e) => {
                    self.last_errors.lock().await.insert(spec.name.clone(), e);
                }
            }
        }
        *self.initialized.lock().await = true;
    }

    pub async fn discovered_tools(&self) -> Vec<DiscoveredMcpTool> {
        let guard = self.servers.lock().await;
        let mut out = Vec::new();
        for srv in guard.values() {
            out.extend(srv.tools.iter().cloned());
        }
        out.sort_by(|a, b| a.qualified_name.cmp(&b.qualified_name));
        out
    }

    pub async fn llm_tool_defs(&self) -> Vec<LlmToolDef> {
        self.discovered_tools()
            .await
            .into_iter()
            .map(|t| LlmToolDef {
                name: t.qualified_name,
                description: format!("[MCP:{}] {}", t.server_name, t.description),
                parameters: t.input_schema,
            })
            .collect()
    }

    pub async fn status_report(&self) -> Value {
        let tools = self.discovered_tools().await;
        let errors = self.last_errors.lock().await.clone();
        let server_names: Vec<String> = self.servers.lock().await.keys().cloned().collect();
        json!({
            "connected_servers": server_names,
            "tools": tools,
            "errors": errors
        })
    }

    pub async fn call_qualified_tool(
        &self,
        qualified_name: &str,
        arguments: &Value,
    ) -> ToolExecResult {
        let Some(rest) = qualified_name.strip_prefix("mcp__") else {
            return ToolExecResult::err("mcp", qualified_name, "Invalid MCP tool name");
        };
        let Some((server_slug, tool_name)) = rest.split_once("__") else {
            return ToolExecResult::err("mcp", qualified_name, "Malformed MCP tool identifier");
        };
        let srv_opt = {
            let guard = self.servers.lock().await;
            guard
                .iter()
                .find(|(k, _)| sanitize_ident(k) == server_slug)
                .map(|(_, v)| Arc::clone(v))
        };
        let Some(srv) = srv_opt else {
            return ToolExecResult::err(
                "mcp",
                qualified_name,
                format!("MCP server '{server_slug}' is not connected. Try /mcp reload."),
            );
        };
        let title = format!("MCP {server_slug}.{tool_name}");
        let id = self.seq.fetch_add(1, Ordering::Relaxed);
        let req = json!({
            "jsonrpc": "2.0",
            "id": id,
            "method": "tools/call",
            "params": {
                "name": tool_name,
                "arguments": arguments
            }
        });

        let mut transport = srv.transport.lock().await;
        let res = match send_jsonrpc(&self.http, &mut transport, &req, Duration::from_secs(45)).await {
            Ok(v) => v,
            Err(e) => return ToolExecResult::err("mcp", title, e),
        };

        let is_err = res.get("isError").and_then(Value::as_bool).unwrap_or(false);
        let output = format_mcp_tool_content(&res);
        if is_err {
            ToolExecResult::err("mcp", title, output)
        } else {
            ToolExecResult::ok("mcp", title, output)
        }
    }

    async fn connect_server(&self, spec: &McpServerSpec) -> Result<ConnectedServer, String> {
        let mut transport = if !spec.url.is_empty() {
            McpTransport::Http(HttpConn {
                url: spec.url.clone(),
                session_id: None,
            })
        } else if !spec.command.is_empty() {
            let mut cmd = Command::new(&spec.command);
            cmd.args(&spec.args)
                .envs(&spec.env)
                .env("HOME", &self.paths.home_dir)
                .stdin(Stdio::piped())
                .stdout(Stdio::piped())
                .stderr(Stdio::null())
                .kill_on_drop(true);
            let mut child = cmd
                .spawn()
                .map_err(|e| format!("Failed spawning MCP server '{}': {e}", spec.name))?;
            let stdin = child
                .stdin
                .take()
                .ok_or_else(|| "Missing MCP child stdin".to_string())?;
            let stdout = child
                .stdout
                .take()
                .ok_or_else(|| "Missing MCP child stdout".to_string())?;
            McpTransport::Stdio(StdioConn {
                _child: child,
                stdin,
                stdout: BufReader::new(stdout),
            })
        } else {
            return Err("Server has neither url nor command".to_string());
        };

        // 1. initialize
        let init_id = self.seq.fetch_add(1, Ordering::Relaxed);
        let init_req = json!({
            "jsonrpc": "2.0",
            "id": init_id,
            "method": "initialize",
            "params": {
                "protocolVersion": "2024-11-05",
                "capabilities": {},
                "clientInfo": { "name": "sevensins", "version": crate::config::DAEMON_VERSION }
            }
        });
        let _ = send_jsonrpc(&self.http, &mut transport, &init_req, Duration::from_secs(15)).await?;

        // 2. notifications/initialized (best-effort for stdio)
        if let McpTransport::Stdio(ref mut s) = transport {
            let notif = json!({
                "jsonrpc": "2.0",
                "method": "notifications/initialized"
            });
            let mut line = serde_json::to_string(&notif).unwrap_or_default();
            line.push('\n');
            let _ = s.stdin.write_all(line.as_bytes()).await;
            let _ = s.stdin.flush().await;
        }

        // 3. tools/list
        let list_id = self.seq.fetch_add(1, Ordering::Relaxed);
        let list_req = json!({
            "jsonrpc": "2.0",
            "id": list_id,
            "method": "tools/list",
            "params": {}
        });
        let list_res = send_jsonrpc(&self.http, &mut transport, &list_req, Duration::from_secs(15)).await?;

        let server_slug = sanitize_ident(&spec.name);
        let mut tools = Vec::new();
        if let Some(arr) = list_res.get("tools").and_then(Value::as_array) {
            for t in arr {
                let Some(tname) = t.get("name").and_then(Value::as_str).filter(|s| !s.is_empty()) else {
                    continue;
                };
                let desc = t
                    .get("description")
                    .and_then(Value::as_str)
                    .unwrap_or("")
                    .to_string();
                let schema = t
                    .get("inputSchema")
                    .cloned()
                    .unwrap_or_else(|| json!({ "type": "object", "properties": {} }));
                tools.push(DiscoveredMcpTool {
                    qualified_name: format!("mcp__{server_slug}__{}", sanitize_ident(tname)),
                    server_name: spec.name.clone(),
                    tool_name: tname.to_string(),
                    description: desc,
                    input_schema: schema,
                });
            }
        }

        Ok(ConnectedServer {
            transport: Mutex::new(transport),
            tools,
        })
    }
}

async fn send_jsonrpc(
    http: &Client,
    transport: &mut McpTransport,
    payload: &Value,
    timeout: Duration,
) -> Result<Value, String> {
    let want_id = payload.get("id").cloned();
    match transport {
        McpTransport::Stdio(conn) => {
            let mut line = serde_json::to_string(payload).map_err(|e| e.to_string())?;
            line.push('\n');
            conn.stdin
                .write_all(line.as_bytes())
                .await
                .map_err(|e| format!("MCP stdio write failed: {e}"))?;
            conn.stdin
                .flush()
                .await
                .map_err(|e| format!("MCP stdio flush failed: {e}"))?;

            let deadline = tokio::time::Instant::now() + timeout;
            loop {
                let rem = deadline.saturating_duration_since(tokio::time::Instant::now());
                if rem.is_zero() {
                    return Err("MCP stdio request timed out".to_string());
                }
                let mut raw = String::new();
                let n = tokio::time::timeout(rem, conn.stdout.read_line(&mut raw))
                    .await
                    .map_err(|_| "MCP stdio read timed out".to_string())?
                    .map_err(|e| format!("MCP stdio read failed: {e}"))?;
                if n == 0 {
                    return Err("MCP stdio server closed stdout".to_string());
                }
                let trimmed = raw.trim();
                if !trimmed.starts_with('{') {
                    continue;
                }
                let Ok(val) = serde_json::from_str::<Value>(trimmed) else {
                    continue;
                };
                if want_id.is_some() && val.get("id") != want_id.as_ref() {
                    continue;
                }
                return unwrap_jsonrpc_result(val);
            }
        }
        McpTransport::Http(conn) => {
            let mut req = http
                .post(&conn.url)
                .header("Accept", "application/json, text/event-stream")
                .timeout(timeout)
                .json(payload);
            if let Some(ref sid) = conn.session_id {
                req = req.header("Mcp-Session-Id", sid);
            }
            let resp = req
                .send()
                .await
                .map_err(|e| format!("MCP HTTP request failed: {e}"))?;
            if let Some(sid) = resp
                .headers()
                .get("mcp-session-id")
                .and_then(|v| v.to_str().ok())
            {
                conn.session_id = Some(sid.to_string());
            }
            if !resp.status().is_success() {
                let code = resp.status().as_u16();
                let body = resp.text().await.unwrap_or_default();
                return Err(format!("MCP HTTP {code}: {}", body.chars().take(240).collect::<String>()));
            }
            let text = resp
                .text()
                .await
                .map_err(|e| format!("MCP HTTP read failed: {e}"))?;
            let val = parse_json_or_sse_jsonrpc(&text)
                .ok_or_else(|| "MCP HTTP response contained no valid JSON-RPC payload".to_string())?;
            unwrap_jsonrpc_result(val)
        }
    }
}

fn parse_json_or_sse_jsonrpc(raw: &str) -> Option<Value> {
    let trimmed = raw.trim();
    if trimmed.starts_with('{') {
        return serde_json::from_str(trimmed).ok();
    }
    let mut last = None;
    for line in trimmed.lines() {
        if let Some(data) = line.strip_prefix("data:").map(str::trim) {
            if data.starts_with('{') {
                if let Ok(v) = serde_json::from_str::<Value>(data) {
                    last = Some(v);
                }
            }
        }
    }
    last
}

fn unwrap_jsonrpc_result(val: Value) -> Result<Value, String> {
    if let Some(err) = val.get("error").filter(|e| !e.is_null()) {
        let msg = err
            .get("message")
            .and_then(Value::as_str)
            .unwrap_or("MCP server error");
        return Err(msg.to_string());
    }
    Ok(val.get("result").cloned().unwrap_or(Value::Null))
}

fn format_mcp_tool_content(res: &Value) -> String {
    if let Some(arr) = res.get("content").and_then(Value::as_array) {
        let parts: Vec<String> = arr
            .iter()
            .filter_map(|item| {
                item.get("text")
                    .and_then(Value::as_str)
                    .map(str::to_string)
                    .or_else(|| serde_json::to_string(item).ok())
            })
            .collect();
        if !parts.is_empty() {
            return parts.join("\n");
        }
    }
    serde_json::to_string_pretty(res).unwrap_or_else(|_| "(empty MCP response)".to_string())
}

pub fn load_mcp_specs(paths: &DaemonPaths, cwd: Option<&Path>) -> Vec<McpServerSpec> {
    let mut by_name: BTreeMap<String, McpServerSpec> = BTreeMap::new();
    let mut files = vec![paths.native_mcp_config_file()];
    if let Some(ws) = cwd {
        files.push(ws.join(".sevensins/mcp.json"));
    }
    for path in files {
        let Ok(raw) = fs::read_to_string(&path) else {
            continue;
        };
        let Ok(val) = serde_json::from_str::<Value>(&raw) else {
            continue;
        };
        let Some(map) = val.get("mcpServers").and_then(Value::as_object) else {
            continue;
        };
        for (name, entry) in map {
            let Some(obj) = entry.as_object() else { continue };
            let url = obj
                .get("serverUrl")
                .or_else(|| obj.get("url"))
                .and_then(Value::as_str)
                .unwrap_or("")
                .trim()
                .to_string();
            let command = obj
                .get("command")
                .and_then(Value::as_str)
                .unwrap_or("")
                .trim()
                .to_string();
            let args: Vec<String> = obj
                .get("args")
                .and_then(Value::as_array)
                .map(|a| {
                    a.iter()
                        .filter_map(|v| v.as_str().map(str::to_string))
                        .collect()
                })
                .unwrap_or_default();
            let env: BTreeMap<String, String> = obj
                .get("env")
                .and_then(Value::as_object)
                .map(|m| {
                    m.iter()
                        .filter_map(|(k, v)| v.as_str().map(|s| (k.clone(), s.to_string())))
                        .collect()
                })
                .unwrap_or_default();
            let enabled = !obj.get("disabled").and_then(Value::as_bool).unwrap_or(false);
            by_name.insert(
                name.clone(),
                McpServerSpec {
                    name: name.clone(),
                    url,
                    command,
                    args,
                    env,
                    enabled,
                },
            );
        }
    }
    by_name.into_values().collect()
}

fn sanitize_ident(raw: &str) -> String {
    raw.chars()
        .map(|c| if c.is_ascii_alphanumeric() || c == '_' { c } else { '_' })
        .collect()
}

#[cfg(test)]
mod tests {
    use super::*;

    const FAKE_MCP_PY: &str = r#"
import sys, json
for line in sys.stdin:
    line = line.strip()
    if not line:
        continue
    req = json.loads(line)
    mid = req.get("id")
    m = req.get("method")
    if mid is None:
        continue
    if m == "initialize":
        res = {"protocolVersion": "2024-11-05", "capabilities": {"tools": {}}, "serverInfo": {"name": "demo"}}
    elif m == "tools/list":
        res = {"tools": [{"name": "ping", "description": "Echo pong", "inputSchema": {"type": "object", "properties": {"msg": {"type": "string"}}}}]}
    elif m == "tools/call":
        arg = req.get("params", {}).get("arguments", {}).get("msg", "")
        res = {"content": [{"type": "text", "text": f"pong:{arg}"}]}
    else:
        res = {}
    print(json.dumps({"jsonrpc": "2.0", "id": mid, "result": res}), flush=True)
"#;

    #[tokio::test]
    async fn stdio_mcp_hub_discovers_and_calls_tools_end_to_end() {
        let dir = std::env::temp_dir().join(format!("sevensins-mcp-{}", uuid::Uuid::new_v4()));
        let paths = DaemonPaths::for_test(&dir);
        paths.ensure_dirs().unwrap();
        let script = dir.join("fake_mcp.py");
        fs::write(&script, FAKE_MCP_PY).unwrap();
        fs::write(
            paths.native_mcp_config_file(),
            json!({
                "mcpServers": {
                    "demo": {
                        "command": "python3",
                        "args": ["-u", script.to_string_lossy()]
                    }
                }
            })
            .to_string(),
        )
        .unwrap();

        #[allow(deprecated)]
        let _ = rustls::crypto::ring::default_provider().install_default();
        let hub = McpHub::new(paths, Client::new());
        hub.reload(None).await;
        let tools = hub.discovered_tools().await;
        assert_eq!(tools.len(), 1);
        assert_eq!(tools[0].qualified_name, "mcp__demo__ping");

        let out = hub
            .call_qualified_tool("mcp__demo__ping", &json!({ "msg": "sevensins" }))
            .await;
        assert!(out.ok, "MCP call failed: {}", out.output);
        assert_eq!(out.output, "pong:sevensins");

        let _ = fs::remove_dir_all(dir);
    }
}
