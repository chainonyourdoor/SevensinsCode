use crate::config::{atomic_write, DaemonPaths};
use reqwest::Client;
use serde::{Deserialize, Serialize};
use serde_json::Value;
use std::collections::BTreeMap;
use std::fs;
use std::time::{Duration, Instant};

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum ApiMode {
    OpenaiCompatible,
    OpenaiResponses,
    AnthropicCompatible,
    GeminiCompatible,
}

impl Default for ApiMode {
    fn default() -> Self {
        Self::OpenaiCompatible
    }
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct CustomProvider {
    pub id: String,
    pub name: String,
    #[serde(default)]
    pub api_mode: ApiMode,
    pub base_url: String,
    #[serde(default)]
    pub headers: BTreeMap<String, String>,
    #[serde(default)]
    pub disabled_headers: Vec<String>,
    #[serde(default)]
    pub api_key: String,
    #[serde(default)]
    pub extra_api_keys: Vec<String>,
    #[serde(default)]
    pub models: Vec<String>,
    #[serde(default)]
    pub default_model: String,
    #[serde(default = "default_true")]
    pub enabled: bool,
}

fn default_true() -> bool {
    true
}

pub fn valid_base_url(raw: &str) -> bool {
    let base = raw.trim();
    let Some(rest) = base
        .strip_prefix("https://")
        .or_else(|| base.strip_prefix("http://"))
    else {
        return false;
    };
    !rest.is_empty()
        && !rest.starts_with('/')
        && !rest.split('/').next().unwrap_or_default().contains('@')
        && !base.contains('\\')
        && !base.chars().any(|c| c.is_whitespace() || c.is_control())
        && reqwest::Url::parse(base).is_ok_and(|url| {
            url.host_str().is_some()
                && url.username().is_empty()
                && url.password().is_none()
                && url.query().is_none()
                && url.fragment().is_none()
        })
}

pub fn valid_custom_header(name: &str, value: &str) -> bool {
    let n = name.trim();
    let v = value.trim();
    if n.is_empty() || v.is_empty() || n.len() > 128 || v.len() > 2048 {
        return false;
    }
    if n.eq_ignore_ascii_case("authorization")
        || n.eq_ignore_ascii_case("host")
        || n.eq_ignore_ascii_case("content-length")
    {
        return false;
    }
    n.bytes()
        .all(|b| b.is_ascii_alphanumeric() || matches!(b, b'-' | b'_'))
        && !v.chars().any(char::is_control)
}

impl CustomProvider {
    pub fn api_base(&self) -> String {
        let base = self.base_url.trim().trim_end_matches('/');
        if self.api_mode == ApiMode::GeminiCompatible
            && reqwest::Url::parse(base).is_ok_and(|url| url.path() == "/")
        {
            format!("{base}/v1beta")
        } else {
            base.to_owned()
        }
    }

    pub fn models_url(&self) -> String {
        let suffix = if self.api_mode == ApiMode::GeminiCompatible {
            "?pageSize=1000"
        } else {
            ""
        };
        format!("{}/models{suffix}", self.api_base())
    }

    pub fn all_api_keys(&self) -> Vec<String> {
        let mut keys = Vec::new();
        let primary = self.api_key.trim();
        if !primary.is_empty() {
            keys.push(primary.to_string());
        }
        for k in &self.extra_api_keys {
            let t = k.trim();
            if !t.is_empty() && !keys.iter().any(|existing| existing == t) {
                keys.push(t.to_string());
            }
        }
        keys
    }

    pub fn authorize(&self, req: reqwest::RequestBuilder) -> reqwest::RequestBuilder {
        self.authorize_with_key(req, self.api_key.trim())
    }

    pub fn authorize_with_key(
        &self,
        mut req: reqwest::RequestBuilder,
        raw_key: &str,
    ) -> reqwest::RequestBuilder {
        let key = raw_key.trim();
        if self.api_mode == ApiMode::AnthropicCompatible {
            req = req.header("anthropic-version", "2023-06-01");
        }
        if !key.is_empty() {
            req = match self.api_mode {
                ApiMode::OpenaiCompatible | ApiMode::OpenaiResponses => req.bearer_auth(key),
                ApiMode::AnthropicCompatible => req.header("x-api-key", key),
                ApiMode::GeminiCompatible => req.header("x-goog-api-key", key),
            };
        }
        for (name, value) in self.active_headers() {
            req = req.header(name, value);
        }
        req
    }

    pub fn active_headers(&self) -> BTreeMap<&str, &str> {
        self.headers
            .iter()
            .filter(|(name, value)| {
                valid_custom_header(name, value)
                    && !self
                        .disabled_headers
                        .iter()
                        .any(|off| off.eq_ignore_ascii_case(name))
            })
            .map(|(name, value)| (name.as_str(), value.as_str()))
            .collect()
    }
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct CustomProviderView {
    pub id: String,
    pub name: String,
    pub api_mode: ApiMode,
    pub base_url: String,
    pub headers: BTreeMap<String, String>,
    #[serde(default)]
    pub disabled_headers: Vec<String>,
    pub has_api_key: bool,
    pub api_key_preview: String,
    pub extra_key_count: usize,
    pub models: Vec<String>,
    pub default_model: String,
    pub enabled: bool,
    pub active: bool,
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
pub struct ProvidersStore {
    pub active_provider_id: Option<String>,
    pub providers: Vec<CustomProvider>,
    #[serde(default)]
    pub fallback_models: Vec<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct ProviderTestResult {
    pub ok: bool,
    pub status_code: u16,
    pub latency_ms: u64,
    pub discovered_models: Vec<String>,
    pub message: String,
}

pub fn collect_all_secret_keys(store: &ProvidersStore) -> Vec<String> {
    let mut secrets = Vec::new();
    for p in &store.providers {
        for key in p.all_api_keys() {
            if key.len() >= 8 && !secrets.contains(&key) {
                secrets.push(key);
            }
        }
    }
    secrets
}

pub fn provider_prefix(id: &str) -> String {
    id.trim().to_string()
}

pub fn mask_key(key: &str) -> String {
    let trimmed = key.trim();
    if trimmed.is_empty() {
        return String::new();
    }
    let chars: Vec<char> = trimmed.chars().collect();
    if chars.len() <= 8 {
        return "••••••••".to_string();
    }
    let head: String = chars[..4].iter().collect();
    let tail: String = chars[chars.len() - 4..].iter().collect();
    format!("{head}…{tail}")
}

pub fn slugify_id(raw: &str) -> String {
    let mut out = String::new();
    let mut prev_dash = false;
    for ch in raw.trim().to_ascii_lowercase().chars() {
        if ch.is_ascii_alphanumeric() {
            out.push(ch);
            prev_dash = false;
        } else if !prev_dash && !out.is_empty() {
            out.push('-');
            prev_dash = true;
        }
    }
    let trimmed = out.trim_matches('-').to_string();
    if trimmed.is_empty() {
        format!("provider-{}", &uuid::Uuid::new_v4().to_string()[..6])
    } else {
        trimmed
    }
}

pub fn load_providers(paths: &DaemonPaths) -> ProvidersStore {
    let raw = match fs::read_to_string(paths.providers_file()) {
        Ok(s) => s,
        Err(_) => return ProvidersStore::default(),
    };
    serde_json::from_str(&raw).unwrap_or_default()
}

/// Loads Agy Account (if signed in), OpenCode Infinite (if installed), plus user Custom Providers.
pub fn load_effective_providers(paths: &DaemonPaths) -> ProvidersStore {
    let mut store = load_providers(paths);
    if let Some(inf) = crate::infinite::build_virtual_provider(paths) {
        store.providers.retain(|p| p.id != inf.id);
        store.providers.insert(0, inf);
    }
    if let Some(agy_prov) = crate::agy::build_virtual_provider(paths) {
        store.providers.retain(|p| p.id != agy_prov.id);
        store.providers.insert(0, agy_prov);
    }
    store
}

pub fn save_providers(paths: &DaemonPaths, store: &ProvidersStore) -> Result<(), String> {
    paths.ensure_dirs()?;
    let json = serde_json::to_string_pretty(store).map_err(|e| e.to_string())?;
    atomic_write(&paths.providers_file(), json.as_bytes(), 0o600)
        .map_err(|e| format!("Failed saving providers: {e}"))
}

pub fn provider_views(store: &ProvidersStore) -> Vec<CustomProviderView> {
    store
        .providers
        .iter()
        .map(|p| CustomProviderView {
            id: p.id.clone(),
            name: p.name.clone(),
            api_mode: p.api_mode,
            base_url: p.base_url.clone(),
            headers: p.headers.clone(),
            disabled_headers: p.disabled_headers.clone(),
            has_api_key: !p.api_key.trim().is_empty(),
            api_key_preview: mask_key(&p.api_key),
            extra_key_count: p.extra_api_keys.len(),
            models: p.models.clone(),
            default_model: p.default_model.clone(),
            enabled: p.enabled,
            active: store.active_provider_id.as_deref() == Some(p.id.as_str()),
        })
        .collect()
}

pub async fn discover_and_test_provider(http: &Client, provider: &CustomProvider) -> ProviderTestResult {
    let url = provider.models_url();
    let started = Instant::now();
    let resp = provider
        .authorize(http.get(&url))
        .timeout(Duration::from_secs(12))
        .send()
        .await;
    let latency_ms = started.elapsed().as_millis() as u64;

    let Ok(r) = resp else {
        return ProviderTestResult {
            ok: false,
            status_code: 0,
            latency_ms,
            discovered_models: Vec::new(),
            message: format!("Network error connecting to {url}"),
        };
    };
    let status_code = r.status().as_u16();
    let body = r.text().await.unwrap_or_default();
    if !(200..300).contains(&status_code) {
        return ProviderTestResult {
            ok: false,
            status_code,
            latency_ms,
            discovered_models: Vec::new(),
            message: format!("HTTP {status_code}: {}", body.chars().take(240).collect::<String>()),
        };
    }

    let mut discovered = Vec::new();
    if let Ok(val) = serde_json::from_str::<Value>(&body) {
        let arr = val
            .get("data")
            .and_then(Value::as_array)
            .or_else(|| val.get("models").and_then(Value::as_array));
        if let Some(items) = arr {
            for item in items {
                let raw_id = item
                    .get("id")
                    .or_else(|| item.get("name"))
                    .and_then(Value::as_str)
                    .unwrap_or("");
                let clean = raw_id.strip_prefix("models/").unwrap_or(raw_id).trim();
                if !clean.is_empty() && !discovered.iter().any(|m| m == clean) {
                    discovered.push(clean.to_string());
                }
            }
        }
    }
    discovered.sort();

    ProviderTestResult {
        ok: true,
        status_code,
        latency_ms,
        message: format!("Connected ({} models discovered in {}ms)", discovered.len(), latency_ms),
        discovered_models: discovered,
    }
}
