//! Multi-provider Web Research & Public HTTP Engine (`web_search`, `web_fetch`,
//! `http_request`) with strict SSRF IP validation and automatic provider fallthrough.

use super::{ToolContext, ToolExecResult};
use crate::config::{atomic_write, DaemonPaths};
use futures_util::future::join_all;
use regex::Regex;
use reqwest::Client;
use serde::{Deserialize, Serialize};
use serde_json::{json, Value};
use std::collections::BTreeMap;
use std::fs;
use std::net::IpAddr;
use std::time::Duration;
use tokio::net::lookup_host;

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
pub struct SearchProvidersConfig {
    #[serde(default)]
    pub exa_key: String,
    #[serde(default)]
    pub tavily_key: String,
    #[serde(default)]
    pub brave_key: String,
    #[serde(default)]
    pub serper_key: String,
    #[serde(default)]
    pub jina_key: String,
    #[serde(default)]
    pub firecrawl_key: String,
    #[serde(default)]
    pub linkup_key: String,
}

impl SearchProvidersConfig {
    pub fn load(paths: &DaemonPaths) -> Self {
        let path = paths.data_dir.join("search-config.json");
        let mut cfg: Self = fs::read_to_string(&path)
            .ok()
            .and_then(|s| serde_json::from_str(&s).ok())
            .unwrap_or_default();
        // Also pick up environment variables when disk fields are empty
        let fill = |field: &mut String, env_name: &str| {
            if field.trim().is_empty() {
                if let Ok(v) = std::env::var(env_name) {
                    if !v.trim().is_empty() {
                        *field = v.trim().to_string();
                    }
                }
            }
        };
        fill(&mut cfg.exa_key, "EXA_API_KEY");
        fill(&mut cfg.tavily_key, "TAVILY_API_KEY");
        fill(&mut cfg.brave_key, "BRAVE_API_KEY");
        fill(&mut cfg.serper_key, "SERPER_API_KEY");
        fill(&mut cfg.jina_key, "JINA_API_KEY");
        fill(&mut cfg.firecrawl_key, "FIRECRAWL_API_KEY");
        fill(&mut cfg.linkup_key, "LINKUP_API_KEY");
        cfg
    }

    pub fn save(&self, paths: &DaemonPaths) -> Result<(), String> {
        let path = paths.data_dir.join("search-config.json");
        let raw = serde_json::to_string_pretty(self).map_err(|e| e.to_string())?;
        atomic_write(&path, raw.as_bytes(), 0o600)
            .map_err(|e| format!("Failed saving search config: {e}"))
    }

    pub fn masked_view(&self) -> Value {
        let status = |k: &str| {
            json!({
                "configured": !k.trim().is_empty(),
                "preview": crate::providers::mask_key(k)
            })
        };
        json!({
            "exa": status(&self.exa_key),
            "tavily": status(&self.tavily_key),
            "brave": status(&self.brave_key),
            "serper": status(&self.serper_key),
            "jina": status(&self.jina_key),
            "firecrawl": status(&self.firecrawl_key),
            "linkup": status(&self.linkup_key),
            "keyless": { "configured": true, "providers": ["duckduckgo", "wikipedia"] }
        })
    }
}

#[derive(Debug, Clone)]
struct SearchHit {
    title: String,
    url: String,
    snippet: String,
}

fn build_public_http() -> Client {
    #[allow(deprecated)]
    let _ = rustls::crypto::ring::default_provider().install_default();
    Client::builder()
        .user_agent("Sevensins/0.2 (+https://github.com/sevensins)")
        .redirect(reqwest::redirect::Policy::none())
        .timeout(Duration::from_secs(20))
        .build()
        .unwrap_or_else(|_| Client::new())
}

pub async fn validate_public_url(raw_url: &str) -> Result<reqwest::Url, String> {
    let url = reqwest::Url::parse(raw_url.trim())
        .map_err(|_| "Invalid URL format".to_string())?;
    if !matches!(url.scheme(), "http" | "https") {
        return Err("Only http:// and https:// URLs are allowed".to_string());
    }
    let host = url
        .host_str()
        .ok_or_else(|| "URL is missing a host".to_string())?;
    let host_lower = host.to_ascii_lowercase();
    if host_lower == "localhost"
        || host_lower.ends_with(".local")
        || host_lower.ends_with(".internal")
        || host_lower == "metadata.google.internal"
    {
        return Err(format!("Blocked non-public host: {host}"));
    }

    if let Ok(ip) = host.trim_matches(['[', ']']).parse::<IpAddr>() {
        if !is_public_ip(ip) {
            return Err(format!("Blocked non-public IP address: {ip}"));
        }
        return Ok(url);
    }

    let port = url.port_or_known_default().unwrap_or(443);
    let addrs = tokio::time::timeout(Duration::from_secs(6), lookup_host((host, port)))
        .await
        .map_err(|_| format!("DNS lookup timed out for {host}"))?
        .map_err(|e| format!("DNS resolution failed for {host}: {e}"))?;

    let mut count = 0usize;
    for sa in addrs {
        count += 1;
        if !is_public_ip(sa.ip()) {
            return Err(format!("Blocked host resolving to private/local IP: {}", sa.ip()));
        }
    }
    if count == 0 {
        return Err(format!("No DNS records found for {host}"));
    }
    Ok(url)
}

pub fn is_public_ip(ip: IpAddr) -> bool {
    match ip {
        IpAddr::V4(v4) => {
            let o = v4.octets();
            !(v4.is_private()
                || v4.is_loopback()
                || v4.is_link_local()
                || v4.is_broadcast()
                || v4.is_documentation()
                || v4.is_unspecified()
                || v4.is_multicast()
                || (o[0] == 100 && (64..=127).contains(&o[1])) // CGNAT 100.64.0.0/10
                || o[0] == 0)
        }
        IpAddr::V6(v6) => {
            let seg = v6.segments();
            !(v6.is_loopback()
                || v6.is_unspecified()
                || v6.is_multicast()
                || (seg[0] & 0xfe00) == 0xfc00 // ULA fc00::/7
                || (seg[0] & 0xffc0) == 0xfe80) // link-local fe80::/10
        }
    }
}

pub async fn web_search(args: &Value, ctx: &ToolContext) -> ToolExecResult {
    let query = match args.get("query").and_then(Value::as_str) {
        Some(q) if !q.trim().is_empty() => q.trim(),
        _ => return ToolExecResult::err("web", "Web search", "query is required"),
    };
    let max_results = args
        .get("max_results")
        .and_then(Value::as_u64)
        .unwrap_or(8)
        .clamp(1, 20) as usize;
    let read_top = args
        .get("read_top")
        .and_then(Value::as_u64)
        .unwrap_or(0)
        .clamp(0, 4) as usize;
    let preferred = args
        .get("provider")
        .and_then(Value::as_str)
        .unwrap_or("auto")
        .trim()
        .to_ascii_lowercase();

    let cfg = SearchProvidersConfig::load(&ctx.paths);
    let http = build_public_http();
    let title = format!("Search: {}", query.chars().take(48).collect::<String>());

    let mut order: Vec<&str> = Vec::new();
    if preferred != "auto" && !preferred.is_empty() {
        order.push(match preferred.as_str() {
            "exa" => "exa",
            "tavily" => "tavily",
            "brave" => "brave",
            "serper" => "serper",
            "jina" => "jina",
            "duckduckgo" | "ddg" => "duckduckgo",
            "wikipedia" | "wiki" => "wikipedia",
            _ => "duckduckgo",
        });
    }
    for cand in ["exa", "tavily", "brave", "serper", "jina", "duckduckgo", "wikipedia"] {
        if !order.contains(&cand) {
            order.push(cand);
        }
    }

    let mut used_provider = "";
    let mut hits: Vec<SearchHit> = Vec::new();
    let mut errors: Vec<String> = Vec::new();

    for prov in order {
        let res = match prov {
            "exa" if !cfg.exa_key.trim().is_empty() => {
                search_exa(&http, &cfg.exa_key, query, max_results).await
            }
            "tavily" if !cfg.tavily_key.trim().is_empty() => {
                search_tavily(&http, &cfg.tavily_key, query, max_results).await
            }
            "brave" if !cfg.brave_key.trim().is_empty() => {
                search_brave(&http, &cfg.brave_key, query, max_results).await
            }
            "serper" if !cfg.serper_key.trim().is_empty() => {
                search_serper(&http, &cfg.serper_key, query, max_results).await
            }
            "jina" if !cfg.jina_key.trim().is_empty() => {
                search_jina(&http, &cfg.jina_key, query, max_results).await
            }
            "duckduckgo" => search_duckduckgo(&http, query, max_results).await,
            "wikipedia" => search_wikipedia(&http, query, max_results).await,
            _ => continue,
        };
        match res {
            Ok(list) if !list.is_empty() => {
                used_provider = prov;
                hits = list;
                break;
            }
            Ok(_) => errors.push(format!("{prov}: 0 results")),
            Err(e) => errors.push(format!("{prov}: {e}")),
        }
    }

    if hits.is_empty() {
        return ToolExecResult::err(
            "web",
            title,
            format!("No web results found.\nAttempts: {}", errors.join("; ")),
        );
    }

    let mut out = format!("Provider: {used_provider} ({} results)\n\n", hits.len());
    for (i, h) in hits.iter().enumerate() {
        out.push_str(&format!("{}. **{}**\n   URL: {}\n", i + 1, h.title, h.url));
        if !h.snippet.is_empty() {
            out.push_str(&format!("   {}\n", h.snippet));
        }
    }

    if read_top > 0 {
        let futs = hits.iter().take(read_top).map(|h| {
            let url = h.url.clone();
            let q = query.to_string();
            let client = http.clone();
            async move {
                match fetch_readable_page(&client, &url).await {
                    Ok(text) => Some((url, extract_passages(&text, &q, 3, 1800))),
                    Err(_) => None,
                }
            }
        });
        let pages: Vec<_> = join_all(futs).await.into_iter().flatten().collect();
        if !pages.is_empty() {
            out.push_str("\n--- Extracted Passages ---\n");
            for (url, excerpt) in pages {
                out.push_str(&format!("\nSource: {url}\n{excerpt}\n"));
            }
        }
    }

    ToolExecResult::ok(
        "web",
        format!("Search ({used_provider}, {} hits)", hits.len()),
        out,
    )
}

pub async fn web_fetch(args: &Value, _ctx: &ToolContext) -> ToolExecResult {
    let url = match args.get("url").and_then(Value::as_str) {
        Some(u) if !u.trim().is_empty() => u.trim(),
        _ => return ToolExecResult::err("web", "Fetch page", "url is required"),
    };
    let query = args.get("query").and_then(Value::as_str).unwrap_or("").trim();
    let offset = args.get("offset").and_then(Value::as_u64).unwrap_or(0) as usize;
    let limit = args
        .get("limit")
        .and_then(Value::as_u64)
        .unwrap_or(12_000)
        .clamp(500, 32_000) as usize;
    let title = format!("Fetch {}", url.chars().take(52).collect::<String>());

    let http = build_public_http();
    let text = match fetch_readable_page(&http, url).await {
        Ok(t) => t,
        Err(e) => return ToolExecResult::err("web", title, e),
    };

    if !query.is_empty() {
        let passages = extract_passages(&text, query, 5, limit);
        return ToolExecResult::ok("web", title, format!("URL: {url}\n\n{passages}"));
    }

    let chars: Vec<char> = text.chars().collect();
    if offset >= chars.len() {
        return ToolExecResult::ok("web", title, format!("Offset {offset} past end ({} chars).", chars.len()));
    }
    let end = (offset + limit).min(chars.len());
    let slice: String = chars[offset..end].iter().collect();
    let footer = if end < chars.len() {
        format!("\n\n[Showing {offset}..{end} of {} chars — pass offset={end} for more]", chars.len())
    } else {
        format!("\n\n[Showing {offset}..{end} of {} chars]", chars.len())
    };
    ToolExecResult::ok("web", title, format!("URL: {url}\n\n{slice}{footer}"))
}

pub async fn http_request(args: &Value, _ctx: &ToolContext) -> ToolExecResult {
    let raw_url = match args.get("url").and_then(Value::as_str) {
        Some(u) if !u.trim().is_empty() => u.trim(),
        _ => return ToolExecResult::err("web", "HTTP request", "url is required"),
    };
    let method_str = args
        .get("method")
        .and_then(Value::as_str)
        .unwrap_or("GET")
        .trim()
        .to_ascii_uppercase();
    let title = format!("{method_str} {}", raw_url.chars().take(48).collect::<String>());

    let parsed = match validate_public_url(raw_url).await {
        Ok(u) => u,
        Err(e) => return ToolExecResult::err("web", title, e),
    };
    let method = match reqwest::Method::from_bytes(method_str.as_bytes()) {
        Ok(m) => m,
        Err(_) => return ToolExecResult::err("web", title, format!("Invalid HTTP method: {method_str}")),
    };

    let http = build_public_http();
    let mut req = http.request(method, parsed);
    if let Some(hdrs) = args.get("headers").and_then(Value::as_object) {
        for (k, v) in hdrs {
            if let Some(vs) = v.as_str() {
                req = req.header(k.as_str(), vs);
            }
        }
    }
    if let Some(body) = args.get("body") {
        if let Some(s) = body.as_str() {
            req = req.body(s.to_string());
        } else if !body.is_null() {
            req = req.json(body);
        }
    }

    let resp = match req.send().await {
        Ok(r) => r,
        Err(e) => return ToolExecResult::err("web", title, format!("HTTP error: {e}")),
    };
    let status = resp.status();
    let hdr_map: BTreeMap<String, String> = resp
        .headers()
        .iter()
        .take(20)
        .map(|(k, v)| (k.to_string(), v.to_str().unwrap_or("").to_string()))
        .collect();
    let body_text = resp.text().await.unwrap_or_default();
    let clipped: String = body_text.chars().take(16_000).collect();
    let out = format!(
        "HTTP {} {}\nHeaders: {}\n\n{}",
        status.as_u16(),
        status.canonical_reason().unwrap_or(""),
        serde_json::to_string(&hdr_map).unwrap_or_default(),
        clipped
    );
    if status.is_success() {
        ToolExecResult::ok("web", title, out)
    } else {
        ToolExecResult::err("web", format!("{title} ({})", status.as_u16()), out)
    }
}

async fn fetch_readable_page(http: &Client, raw_url: &str) -> Result<String, String> {
    let mut current = raw_url.to_string();
    // Follow up to 3 redirects manually while validating every hop for SSRF safety
    for _ in 0..4 {
        let valid = validate_public_url(&current).await?;
        let resp = http
            .get(valid.clone())
            .header("Accept", "text/html,text/plain,application/json;q=0.9,*/*;q=0.5")
            .send()
            .await
            .map_err(|e| format!("Fetch failed: {e}"))?;
        if resp.status().is_redirection() {
            if let Some(loc) = resp.headers().get("location").and_then(|v| v.to_str().ok()) {
                if let Ok(next_url) = valid.join(loc) {
                    current = next_url.to_string();
                    continue;
                }
            }
        }
        if !resp.status().is_success() {
            return Err(format!("HTTP {} fetching {}", resp.status().as_u16(), current));
        }
        let ct = resp
            .headers()
            .get("content-type")
            .and_then(|v| v.to_str().ok())
            .unwrap_or("")
            .to_ascii_lowercase();
        let bytes = resp.bytes().await.map_err(|e| format!("Read error: {e}"))?;
        let capped = &bytes[..bytes.len().min(2 * 1024 * 1024)];
        let text = String::from_utf8_lossy(capped);
        if ct.contains("html") || text.trim_start().starts_with('<') {
            return Ok(html_to_readable_text(&text));
        }
        return Ok(text.to_string());
    }
    Err("Too many redirects".to_string())
}

pub fn html_to_readable_text(html: &str) -> String {
    let re_strip = Regex::new(
        r"(?is)<script[^>]*>.*?</script>|<style[^>]*>.*?</style>|<noscript[^>]*>.*?</noscript>|<svg[^>]*>.*?</svg>|<head[^>]*>.*?</head>",
    )
    .unwrap();
    let no_scripts = re_strip.replace_all(html, " ");
    let re_block = Regex::new(r"(?i)</?(p|div|br|li|h[1-6]|tr|section|article|pre)[^>]*>").unwrap();
    let with_newlines = re_block.replace_all(&no_scripts, "\n");
    let re_tags = Regex::new(r"(?is)<[^>]+>").unwrap();
    let plain = re_tags.replace_all(&with_newlines, " ");
    let decoded = decode_basic_entities(&plain);
    let mut lines = Vec::new();
    for line in decoded.lines() {
        let collapsed: String = line.split_whitespace().collect::<Vec<_>>().join(" ");
        if !collapsed.is_empty() {
            lines.push(collapsed);
        }
    }
    lines.join("\n")
}

fn decode_basic_entities(s: &str) -> String {
    s.replace("&amp;", "&")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&quot;", "\"")
        .replace("&#39;", "'")
        .replace("&apos;", "'")
        .replace("&nbsp;", " ")
}

fn extract_passages(text: &str, query: &str, max_passages: usize, max_chars: usize) -> String {
    let terms: Vec<String> = query
        .split_whitespace()
        .map(|t| t.trim_matches(|c: char| !c.is_alphanumeric()).to_ascii_lowercase())
        .filter(|t| t.len() >= 3)
        .collect();
    let paragraphs: Vec<&str> = text.lines().filter(|l| l.len() >= 30).collect();
    let mut scored: Vec<(usize, &str)> = paragraphs
        .into_iter()
        .map(|p| {
            let low = p.to_ascii_lowercase();
            let score = terms.iter().filter(|t| low.contains(t.as_str())).count();
            (score, p)
        })
        .filter(|(s, _)| *s > 0)
        .collect();
    scored.sort_by(|a, b| b.0.cmp(&a.0));
    if scored.is_empty() {
        return text.chars().take(max_chars).collect();
    }
    let mut out = String::new();
    for (_, p) in scored.into_iter().take(max_passages) {
        if out.len() + p.len() + 4 > max_chars {
            break;
        }
        out.push_str("- ");
        out.push_str(p);
        out.push('\n');
    }
    out
}

async fn search_exa(http: &Client, key: &str, query: &str, n: usize) -> Result<Vec<SearchHit>, String> {
    let resp = http
        .post("https://api.exa.ai/search")
        .header("x-api-key", key.trim())
        .json(&json!({
            "query": query,
            "numResults": n,
            "contents": { "highlights": { "numSentences": 3 } }
        }))
        .send()
        .await
        .map_err(|e| e.to_string())?;
    if !resp.status().is_success() {
        return Err(format!("HTTP {}", resp.status().as_u16()));
    }
    let v: Value = resp.json().await.map_err(|e| e.to_string())?;
    let mut out = Vec::new();
    if let Some(arr) = v.get("results").and_then(Value::as_array) {
        for item in arr {
            let url = item["url"].as_str().unwrap_or("").to_string();
            let title = item["title"].as_str().unwrap_or(&url).to_string();
            let snippet = item["highlights"]
                .as_array()
                .and_then(|a| a.first())
                .and_then(Value::as_str)
                .or_else(|| item["text"].as_str())
                .unwrap_or("")
                .chars()
                .take(320)
                .collect();
            if !url.is_empty() {
                out.push(SearchHit { title, url, snippet });
            }
        }
    }
    Ok(out)
}

async fn search_tavily(http: &Client, key: &str, query: &str, n: usize) -> Result<Vec<SearchHit>, String> {
    let resp = http
        .post("https://api.tavily.com/search")
        .json(&json!({
            "api_key": key.trim(),
            "query": query,
            "max_results": n
        }))
        .send()
        .await
        .map_err(|e| e.to_string())?;
    if !resp.status().is_success() {
        return Err(format!("HTTP {}", resp.status().as_u16()));
    }
    let v: Value = resp.json().await.map_err(|e| e.to_string())?;
    let mut out = Vec::new();
    if let Some(arr) = v.get("results").and_then(Value::as_array) {
        for item in arr {
            let url = item["url"].as_str().unwrap_or("").to_string();
            let title = item["title"].as_str().unwrap_or(&url).to_string();
            let snippet = item["content"].as_str().unwrap_or("").chars().take(320).collect();
            if !url.is_empty() {
                out.push(SearchHit { title, url, snippet });
            }
        }
    }
    Ok(out)
}

async fn search_brave(http: &Client, key: &str, query: &str, n: usize) -> Result<Vec<SearchHit>, String> {
    let resp = http
        .get("https://api.search.brave.com/res/v1/web/search")
        .header("X-Subscription-Token", key.trim())
        .query(&[("q", query), ("count", &n.to_string())])
        .send()
        .await
        .map_err(|e| e.to_string())?;
    if !resp.status().is_success() {
        return Err(format!("HTTP {}", resp.status().as_u16()));
    }
    let v: Value = resp.json().await.map_err(|e| e.to_string())?;
    let mut out = Vec::new();
    if let Some(arr) = v
        .get("web")
        .and_then(|w| w.get("results"))
        .and_then(Value::as_array)
    {
        for item in arr {
            let url = item["url"].as_str().unwrap_or("").to_string();
            let title = item["title"].as_str().unwrap_or(&url).to_string();
            let snippet = item["description"].as_str().unwrap_or("").chars().take(320).collect();
            if !url.is_empty() {
                out.push(SearchHit { title, url, snippet });
            }
        }
    }
    Ok(out)
}

async fn search_serper(http: &Client, key: &str, query: &str, n: usize) -> Result<Vec<SearchHit>, String> {
    let resp = http
        .post("https://google.serper.dev/search")
        .header("X-API-KEY", key.trim())
        .json(&json!({ "q": query, "num": n }))
        .send()
        .await
        .map_err(|e| e.to_string())?;
    if !resp.status().is_success() {
        return Err(format!("HTTP {}", resp.status().as_u16()));
    }
    let v: Value = resp.json().await.map_err(|e| e.to_string())?;
    let mut out = Vec::new();
    if let Some(arr) = v.get("organic").and_then(Value::as_array) {
        for item in arr {
            let url = item["link"].as_str().unwrap_or("").to_string();
            let title = item["title"].as_str().unwrap_or(&url).to_string();
            let snippet = item["snippet"].as_str().unwrap_or("").chars().take(320).collect();
            if !url.is_empty() {
                out.push(SearchHit { title, url, snippet });
            }
        }
    }
    Ok(out)
}

async fn search_jina(http: &Client, key: &str, query: &str, n: usize) -> Result<Vec<SearchHit>, String> {
    let resp = http
        .get("https://s.jina.ai/")
        .bearer_auth(key.trim())
        .header("Accept", "application/json")
        .query(&[("q", query)])
        .send()
        .await
        .map_err(|e| e.to_string())?;
    if !resp.status().is_success() {
        return Err(format!("HTTP {}", resp.status().as_u16()));
    }
    let v: Value = resp.json().await.map_err(|e| e.to_string())?;
    let mut out = Vec::new();
    if let Some(arr) = v.get("data").and_then(Value::as_array) {
        for item in arr.iter().take(n) {
            let url = item["url"].as_str().unwrap_or("").to_string();
            let title = item["title"].as_str().unwrap_or(&url).to_string();
            let snippet = item["description"]
                .as_str()
                .or_else(|| item["content"].as_str())
                .unwrap_or("")
                .chars()
                .take(320)
                .collect();
            if !url.is_empty() {
                out.push(SearchHit { title, url, snippet });
            }
        }
    }
    Ok(out)
}

async fn search_duckduckgo(http: &Client, query: &str, n: usize) -> Result<Vec<SearchHit>, String> {
    let resp = http
        .post("https://html.duckduckgo.com/html/")
        .form(&[("q", query)])
        .send()
        .await
        .map_err(|e| e.to_string())?;
    if !resp.status().is_success() {
        return Err(format!("HTTP {}", resp.status().as_u16()));
    }
    let html = resp.text().await.map_err(|e| e.to_string())?;
    let re = Regex::new(r#"(?is)<a[^>]*class="result__a"[^>]*href="([^"]+)"[^>]*>(.*?)</a>"#).unwrap();
    let re_tag = Regex::new(r"(?is)<[^>]+>").unwrap();
    let mut out = Vec::new();
    for cap in re.captures_iter(&html).take(n) {
        let raw_href = decode_basic_entities(&cap[1]);
        let url = extract_ddg_url(&raw_href);
        let title = decode_basic_entities(&re_tag.replace_all(&cap[2], "")).trim().to_string();
        if !url.is_empty() && url.starts_with("http") {
            out.push(SearchHit {
                title: if title.is_empty() { url.clone() } else { title },
                url,
                snippet: String::new(),
            });
        }
    }
    Ok(out)
}

fn extract_ddg_url(href: &str) -> String {
    if let Some(pos) = href.find("uddg=") {
        let rest = &href[pos + 5..];
        let encoded = rest.split('&').next().unwrap_or(rest);
        return percent_decode(encoded);
    }
    if href.starts_with("//") {
        format!("https:{href}")
    } else {
        href.to_string()
    }
}

fn percent_decode(s: &str) -> String {
    let mut bytes = Vec::with_capacity(s.len());
    let raw = s.as_bytes();
    let mut i = 0;
    while i < raw.len() {
        if raw[i] == b'%' && i + 2 < raw.len() {
            if let Ok(hex) = std::str::from_utf8(&raw[i + 1..i + 3]) {
                if let Ok(b) = u8::from_str_radix(hex, 16) {
                    bytes.push(b);
                    i += 3;
                    continue;
                }
            }
        }
        bytes.push(if raw[i] == b'+' { b' ' } else { raw[i] });
        i += 1;
    }
    String::from_utf8_lossy(&bytes).to_string()
}

async fn search_wikipedia(http: &Client, query: &str, n: usize) -> Result<Vec<SearchHit>, String> {
    let resp = http
        .get("https://en.wikipedia.org/w/api.php")
        .query(&[
            ("action", "query"),
            ("list", "search"),
            ("srsearch", query),
            ("srlimit", &n.to_string()),
            ("format", "json"),
        ])
        .send()
        .await
        .map_err(|e| e.to_string())?;
    if !resp.status().is_success() {
        return Err(format!("HTTP {}", resp.status().as_u16()));
    }
    let v: Value = resp.json().await.map_err(|e| e.to_string())?;
    let re_tag = Regex::new(r"(?is)<[^>]+>").unwrap();
    let mut out = Vec::new();
    if let Some(arr) = v
        .get("query")
        .and_then(|q| q.get("search"))
        .and_then(Value::as_array)
    {
        for item in arr {
            let title = item["title"].as_str().unwrap_or("").to_string();
            let snippet = decode_basic_entities(&re_tag.replace_all(
                item["snippet"].as_str().unwrap_or(""),
                "",
            ));
            if !title.is_empty() {
                let slug = title.replace(' ', "_");
                out.push(SearchHit {
                    title,
                    url: format!("https://en.wikipedia.org/wiki/{slug}"),
                    snippet,
                });
            }
        }
    }
    Ok(out)
}

/// Linux headless browser automation tool: inspects rendered DOM text, evaluates JS,
/// or captures a PNG screenshot using headless Chromium / Playwright when installed,
/// falling back cleanly to HTTP fetch + HTML text extraction for `open`.
pub async fn browser_inspect(args: &Value, ctx: &ToolContext) -> ToolExecResult {
    let action = args.get("action").and_then(Value::as_str).unwrap_or("open");
    let url = match args.get("url").and_then(Value::as_str).map(str::trim) {
        Some(u) if u.starts_with("http://") || u.starts_with("https://") => u.to_string(),
        _ => return ToolExecResult::err("web", "Browser inspect", "Valid http(s):// url is required"),
    };
    let title = format!("Browser {action} {url}");

    // Allow localhost/loopback for testing local dev servers; enforce SSRF guard for other private IPs
    let is_local = url.starts_with("http://127.0.0.1")
        || url.starts_with("http://localhost")
        || url.starts_with("http://[::1]");
    if !is_local {
        if let Err(e) = validate_public_url(&url).await {
            return ToolExecResult::err("web", title, e);
        }
    }

    let blood_bin = ["blood-browser"]
        .iter()
        .find(|bin| {
            std::process::Command::new("sh")
                .args(["-lc", &format!("command -v {bin} >/dev/null 2>&1")])
                .status()
                .map(|s| s.success())
                .unwrap_or(false)
        })
        .copied();

    let chromium_bin = ["chromium", "chromium-browser", "google-chrome"]
        .iter()
        .find(|bin| {
            std::process::Command::new("sh")
                .args(["-lc", &format!("command -v {bin} >/dev/null 2>&1")])
                .status()
                .map(|s| s.success())
                .unwrap_or(false)
        })
        .copied();

    match action {
        "screenshot" => {
            let rel_out = args
                .get("output_path")
                .and_then(Value::as_str)
                .map(str::trim)
                .filter(|s| !s.is_empty())
                .unwrap_or("browser-screenshot.png");
            let out_path = if std::path::Path::new(rel_out).is_absolute() {
                std::path::PathBuf::from(rel_out)
            } else {
                ctx.cwd.join(rel_out)
            };
            let out_str = out_path.to_string_lossy().to_string();

            if let Some(bb) = blood_bin {
                let status = tokio::process::Command::new(bb)
                    .args(["screenshot", &url, "--full-page", "-o", &out_str])
                    .output()
                    .await;
                match status {
                    Ok(o) if o.status.success() && out_path.exists() => {
                        let size = fs::metadata(&out_path).map(|m| m.len()).unwrap_or(0);
                        return ToolExecResult::ok(
                            "web",
                            title,
                            format!("Saved screenshot via blood-browser to `{out_str}` ({size} bytes)."),
                        );
                    }
                    Ok(o) if chromium_bin.is_none() => {
                        return ToolExecResult::err(
                            "web",
                            title,
                            format!(
                                "blood-browser screenshot failed: {}",
                                String::from_utf8_lossy(&o.stderr).trim()
                            ),
                        );
                    }
                    Err(e) if chromium_bin.is_none() => {
                        return ToolExecResult::err("web", title, format!("Failed running {bb}: {e}"));
                    }
                    _ => {}
                }
            }

            let Some(bin) = chromium_bin else {
                return ToolExecResult::err(
                    "web",
                    title,
                    "No headless browser installed. Install Blood Browser (26 MB) or Chromium in Settings → Linux Tools.",
                );
            };
            let status = tokio::process::Command::new(bin)
                .args([
                    "--headless=new",
                    "--no-sandbox",
                    "--disable-gpu",
                    "--window-size=1280,800",
                    &format!("--screenshot={out_str}"),
                    &url,
                ])
                .output()
                .await;
            match status {
                Ok(o) if o.status.success() && out_path.exists() => {
                    let size = fs::metadata(&out_path).map(|m| m.len()).unwrap_or(0);
                    ToolExecResult::ok(
                        "web",
                        title,
                        format!("Saved screenshot to `{out_str}` ({size} bytes)."),
                    )
                }
                Ok(o) => ToolExecResult::err(
                    "web",
                    title,
                    format!(
                        "Chromium screenshot failed: {}",
                        String::from_utf8_lossy(&o.stderr).trim()
                    ),
                ),
                Err(e) => ToolExecResult::err("web", title, format!("Failed running {bin}: {e}")),
            }
        }
        "eval" => {
            let script = args.get("script").and_then(Value::as_str).unwrap_or("document.title");
            if let Some(bb) = blood_bin {
                let out = tokio::process::Command::new(bb)
                    .args(["eval", &url, "--script", script])
                    .output()
                    .await;
                if let Ok(o) = out {
                    if o.status.success() {
                        return ToolExecResult::ok(
                            "web",
                            title,
                            String::from_utf8_lossy(&o.stdout)
                                .trim()
                                .chars()
                                .take(12_000)
                                .collect::<String>(),
                        );
                    }
                }
            }

            let node_script = format!(
                "const {{ chromium }} = require('playwright');\n\
                 (async () => {{\n\
                   const b = await chromium.launch({{ args: ['--no-sandbox'] }});\n\
                   const p = await b.newPage();\n\
                   await p.goto({url_json}, {{ waitUntil: 'domcontentloaded', timeout: 25000 }});\n\
                   const res = await p.evaluate(() => ({script}));\n\
                   console.log(typeof res === 'string' ? res : JSON.stringify(res, null, 2));\n\
                   await b.close();\n\
                 }})().catch(e => {{ console.error(e.message || e); process.exit(1); }});",
                url_json = serde_json::to_string(&url).unwrap_or_else(|_| "\"\"".to_string()),
                script = script
            );
            let out = tokio::process::Command::new("node")
                .args(["-e", &node_script])
                .output()
                .await;
            match out {
                Ok(o) if o.status.success() => ToolExecResult::ok(
                    "web",
                    title,
                    String::from_utf8_lossy(&o.stdout).trim().chars().take(12_000).collect::<String>(),
                ),
                Ok(o) => ToolExecResult::err(
                    "web",
                    title,
                    format!(
                        "JS eval failed (install Blood Browser or Playwright in Settings → Linux Tools): {}",
                        String::from_utf8_lossy(&o.stderr).trim()
                    ),
                ),
                Err(e) => ToolExecResult::err("web", title, format!("Node/Playwright unavailable: {e}")),
            }
        }
        _ => {
            // Prefer Blood Browser clean Markdown rendering when installed
            if let Some(bb) = blood_bin {
                if let Ok(o) = tokio::process::Command::new(bb)
                    .args(["markdown", &url])
                    .output()
                    .await
                {
                    if o.status.success() {
                        let md = String::from_utf8_lossy(&o.stdout);
                        if !md.trim().is_empty() {
                            let clipped: String = md.chars().take(16_000).collect();
                            return ToolExecResult::ok(
                                "web",
                                title,
                                format!("[Blood Browser rendered Markdown]\n{clipped}"),
                            );
                        }
                    }
                }
            }
            // Render DOM via headless Chromium --dump-dom if available, else clean HTTP fetch fallback
            if let Some(bin) = chromium_bin {
                if let Ok(o) = tokio::process::Command::new(bin)
                    .args([
                        "--headless=new",
                        "--no-sandbox",
                        "--disable-gpu",
                        "--dump-dom",
                        &url,
                    ])
                    .output()
                    .await
                {
                    if o.status.success() {
                        let html = String::from_utf8_lossy(&o.stdout);
                        let readable = html_to_readable_text(&html);
                        let clipped: String = readable.chars().take(16_000).collect();
                        return ToolExecResult::ok(
                            "web",
                            title,
                            format!("[Headless {bin} rendered DOM]\n{clipped}"),
                        );
                    }
                }
            }
            let http_client = Client::builder()
                .timeout(Duration::from_secs(20))
                .user_agent("SevensinsCode/0.1")
                .build();
            let req_res = match http_client {
                Ok(c) => c.get(&url).send().await,
                Err(e) => return ToolExecResult::err("web", title, format!("HTTP client error: {e}")),
            };
            match req_res {
                Ok(resp) => {
                    let status = resp.status().as_u16();
                    let body = resp.text().await.unwrap_or_default();
                    let readable = html_to_readable_text(&body);
                    let clipped: String = readable.chars().take(14_000).collect();
                    ToolExecResult::ok(
                        "web",
                        title,
                        format!("[HTTP {status} fallback — install Blood Browser or Chromium in Linux Tools for JS DOM rendering]\n{clipped}"),
                    )
                }
                Err(e) => ToolExecResult::err("web", title, format!("Browser request failed: {e}")),
            }
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn ssrf_guard_blocks_private_and_loopback_ips() {
        assert!(!is_public_ip("127.0.0.1".parse().unwrap()));
        assert!(!is_public_ip("10.0.0.1".parse().unwrap()));
        assert!(!is_public_ip("192.168.1.5".parse().unwrap()));
        assert!(!is_public_ip("169.254.169.254".parse().unwrap()));
        assert!(!is_public_ip("100.64.0.1".parse().unwrap()));
        assert!(!is_public_ip("::1".parse().unwrap()));
        assert!(is_public_ip("1.1.1.1".parse().unwrap()));
        assert!(is_public_ip("8.8.8.8".parse().unwrap()));
    }

    #[test]
    fn html_to_text_strips_scripts_and_tags() {
        let html = "<html><head><style>body{color:red}</style></head><body><h1>Hello</h1><script>alert(1)</script><p>World &amp; Rust</p></body></html>";
        let text = html_to_readable_text(html);
        assert!(text.contains("Hello"));
        assert!(text.contains("World & Rust"));
        assert!(!text.contains("alert"));
        assert!(!text.contains("color:red"));
    }
}
