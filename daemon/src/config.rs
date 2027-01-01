use serde::{Deserialize, Serialize};
use std::collections::HashMap;
use std::fs;
use std::io::Write;
use std::os::unix::fs::PermissionsExt;
use std::path::{Path, PathBuf};

pub const DAEMON_VERSION: &str = env!("CARGO_PKG_VERSION");

#[derive(Debug, Clone)]
pub struct DaemonPaths {
    pub data_dir: PathBuf,
    pub home_dir: PathBuf,
    pub token_file: PathBuf,
    pub bin_dir: PathBuf,
}

impl DaemonPaths {
    pub fn from_env() -> Self {
        let data_dir = std::env::var("SEVENSINSCODE_DATA_DIR")
            .map(PathBuf::from)
            .unwrap_or_else(|_| PathBuf::from("/var/lib/sevensinscode"));
        let home_dir = std::env::var("SEVENSINSCODE_HOME")
            .or_else(|_| std::env::var("HOME"))
            .map(PathBuf::from)
            .unwrap_or_else(|_| PathBuf::from("/root"));
        let token_file = std::env::var("SEVENSINSCODE_TOKEN_FILE")
            .map(PathBuf::from)
            .unwrap_or_else(|_| PathBuf::from("/etc/sevensinscode/token"));
        let bin_dir = std::env::var("SEVENSINSCODE_BIN_DIR")
            .map(PathBuf::from)
            .unwrap_or_else(|_| PathBuf::from("/usr/local/bin"));
        Self {
            data_dir,
            home_dir,
            token_file,
            bin_dir,
        }
    }

    pub fn ensure_dirs(&self) -> Result<(), String> {
        for d in [
            &self.data_dir,
            &self.uploads_dir(),
            &self.default_workspace(),
        ] {
            fs::create_dir_all(d).map_err(|e| format!("Failed creating {}: {e}", d.display()))?;
        }
        if let Some(p) = self.token_file.parent() {
            let _ = fs::create_dir_all(p);
        }
        Ok(())
    }

    pub fn uploads_dir(&self) -> PathBuf {
        self.data_dir.join("uploads")
    }

    pub fn providers_file(&self) -> PathBuf {
        self.data_dir.join("providers.json")
    }

    pub fn memories_file(&self) -> PathBuf {
        self.data_dir.join("memories.json")
    }

    pub fn prefs_file(&self) -> PathBuf {
        self.data_dir.join("prefs.json")
    }

    pub fn engine_db_file(&self) -> PathBuf {
        self.data_dir.join("engine.db")
    }

    pub fn native_mcp_config_file(&self) -> PathBuf {
        self.data_dir.join("mcp_config.json")
    }

    pub fn default_workspace(&self) -> PathBuf {
        self.home_dir.join("workspace")
    }

    pub fn user_config_dir(&self) -> PathBuf {
        self.home_dir.join(".sevensinscode")
    }

    pub fn claude_dir(&self) -> PathBuf {
        self.home_dir.join(".claude")
    }

    pub fn opencode_infinite_root(&self) -> PathBuf {
        self.home_dir.join(".local/share/opencode-infinite-plugin")
    }

    pub fn opencode_infinite_plugin_dir(&self) -> PathBuf {
        self.opencode_infinite_root().join("plugin")
    }

    pub fn opencode_infinite_state_dir(&self) -> PathBuf {
        self.home_dir.join(".config/opencode-infinite-plugin")
    }

    pub fn infinite_cache_file(&self) -> PathBuf {
        self.data_dir.join("infinite_cache.json")
    }

    #[cfg(test)]
    pub fn for_test(dir: &Path) -> Self {
        Self {
            data_dir: dir.join("data"),
            home_dir: dir.join("home"),
            token_file: dir.join("etc/token"),
            bin_dir: dir.join("bin"),
        }
    }
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct DaemonPrefs {
    #[serde(default)]
    pub auto_approve: bool,
    #[serde(default)]
    pub last_cwd: Option<String>,
    #[serde(default)]
    pub last_config: HashMap<String, String>,
}

impl Default for DaemonPrefs {
    fn default() -> Self {
        Self {
            auto_approve: false,
            last_cwd: None,
            last_config: HashMap::new(),
        }
    }
}

pub fn load_daemon_prefs(paths: &DaemonPaths) -> DaemonPrefs {
    let raw = match fs::read_to_string(paths.prefs_file()) {
        Ok(s) => s,
        Err(_) => return DaemonPrefs::default(),
    };
    serde_json::from_str(&raw).unwrap_or_default()
}

pub fn save_daemon_prefs(paths: &DaemonPaths, prefs: &DaemonPrefs) -> Result<(), String> {
    let _ = paths.ensure_dirs();
    let json = serde_json::to_string_pretty(prefs).map_err(|e| e.to_string())?;
    atomic_write(&paths.prefs_file(), json.as_bytes(), 0o600)
        .map_err(|e| format!("Failed saving prefs: {e}"))
}

pub fn atomic_write(path: &Path, data: &[u8], mode: u32) -> std::io::Result<()> {
    if let Some(parent) = path.parent() {
        fs::create_dir_all(parent)?;
    }
    let tmp = path.with_extension(format!("tmp-{}", uuid::Uuid::new_v4()));
    {
        let mut f = fs::File::create(&tmp)?;
        f.write_all(data)?;
        f.sync_all()?;
    }
    fs::set_permissions(&tmp, fs::Permissions::from_mode(mode))?;
    fs::rename(&tmp, path)?;
    Ok(())
}
