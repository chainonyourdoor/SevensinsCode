//! Agent Profiles system (Hermes-style SOUL.md, AGENTS.md, profile-scoped Memory & Skills)
//! plus approval-gated self-learned skill proposals shared across ALL models (Custom, Agy, OpenCode).

use crate::config::{atomic_write, DaemonPaths};
use serde::{Deserialize, Serialize};
use std::collections::BTreeSet;
use std::fs;
use std::path::PathBuf;

pub const DEFAULT_PROFILE_ID: &str = "default";

const DEFAULT_SOUL_MD: &str = "# SOUL.md\n\n\
You are a capable, grounded software engineering partner working directly inside Linux.\n\
Be concise, honest about verification, and ship complete working solutions without filler.\n";

const DEFAULT_AGENTS_MD: &str = "# AGENTS.md\n\n\
- Inspect relevant files before editing and preserve existing project conventions.\n\
- Verify changes with real builds or tests whenever available; report clearly what was checked.\n\
- Keep edits minimal, clean, and maintainable.\n";

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct AgentProfileMeta {
    pub id: String,
    pub name: String,
    #[serde(default)]
    pub description: String,
    #[serde(default = "default_true")]
    pub auto_learn_skills: bool,
    #[serde(default)]
    pub created_at: i64,
    #[serde(default)]
    pub updated_at: i64,
}

fn default_true() -> bool {
    true
}

#[derive(Debug, Clone, Serialize, Deserialize, Default)]
pub struct ProfilesStore {
    #[serde(default)]
    pub active_profile_id: String,
    #[serde(default)]
    pub profiles: Vec<AgentProfileMeta>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct ProfileMemoryItem {
    pub id: String,
    pub content: String,
    #[serde(default = "default_true")]
    pub enabled: bool,
    #[serde(default)]
    pub created_at: i64,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct ProfileSkillItem {
    pub slug: String,
    pub name: String,
    #[serde(default)]
    pub description: String,
    #[serde(default)]
    pub content: String,
    #[serde(default = "default_true")]
    pub enabled: bool,
    #[serde(default)]
    pub learned_from: String,
    #[serde(default)]
    pub created_at: i64,
    #[serde(default)]
    pub updated_at: i64,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct PendingSkillProposal {
    pub id: String,
    pub profile_id: String,
    #[serde(default)]
    pub profile_name: String,
    #[serde(default)]
    pub session_id: String,
    pub slug: String,
    pub name: String,
    pub description: String,
    pub content: String,
    #[serde(default)]
    pub created_at: i64,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct AgentProfileSummary {
    pub id: String,
    pub name: String,
    pub description: String,
    pub auto_learn_skills: bool,
    pub active: bool,
    pub memories_count: usize,
    pub skills_count: usize,
    pub created_at: i64,
    pub updated_at: i64,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct AgentProfileDetail {
    pub id: String,
    pub name: String,
    pub description: String,
    pub auto_learn_skills: bool,
    pub soul: String,
    pub agents: String,
    pub memories: Vec<ProfileMemoryItem>,
    pub skills: Vec<ProfileSkillItem>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct ProfilesOverview {
    pub active_profile_id: String,
    pub profiles: Vec<AgentProfileSummary>,
    pub active: AgentProfileDetail,
    pub pending_skills: Vec<PendingSkillProposal>,
}

fn now_ms() -> i64 {
    chrono::Utc::now().timestamp_millis()
}

pub fn profiles_root(paths: &DaemonPaths) -> PathBuf {
    paths.data_dir.join("profiles")
}

fn profiles_store_file(paths: &DaemonPaths) -> PathBuf {
    profiles_root(paths).join("profiles.json")
}

fn pending_skills_file(paths: &DaemonPaths) -> PathBuf {
    profiles_root(paths).join("pending_skills.json")
}

pub fn profile_dir(paths: &DaemonPaths, profile_id: &str) -> PathBuf {
    profiles_root(paths).join(sanitize_slug(profile_id))
}

fn profile_soul_file(paths: &DaemonPaths, profile_id: &str) -> PathBuf {
    profile_dir(paths, profile_id).join("SOUL.md")
}

fn profile_agents_file(paths: &DaemonPaths, profile_id: &str) -> PathBuf {
    profile_dir(paths, profile_id).join("AGENTS.md")
}

fn profile_memories_file(paths: &DaemonPaths, profile_id: &str) -> PathBuf {
    profile_dir(paths, profile_id).join("memories.json")
}

fn profile_memory_md_file(paths: &DaemonPaths, profile_id: &str) -> PathBuf {
    profile_dir(paths, profile_id).join("MEMORY.md")
}

pub fn profile_skills_dir(paths: &DaemonPaths, profile_id: &str) -> PathBuf {
    profile_dir(paths, profile_id).join("skills")
}

pub fn sanitize_slug(raw: &str) -> String {
    let mut out = String::new();
    let mut prev_dash = false;
    for ch in raw.trim().chars() {
        let low = ch.to_ascii_lowercase();
        if low.is_ascii_alphanumeric() {
            out.push(low);
            prev_dash = false;
        } else if !out.is_empty() && !prev_dash {
            out.push('-');
            prev_dash = true;
        }
        if out.len() >= 48 {
            break;
        }
    }
    let trimmed = out.trim_matches('-').to_string();
    if trimmed.is_empty() {
        format!("item-{}", &uuid::Uuid::new_v4().to_string()[..8])
    } else {
        trimmed
    }
}

pub fn ensure_profiles_store(paths: &DaemonPaths) -> ProfilesStore {
    let _ = fs::create_dir_all(profiles_root(paths));
    let mut store: ProfilesStore = fs::read_to_string(profiles_store_file(paths))
        .ok()
        .and_then(|s| serde_json::from_str(&s).ok())
        .unwrap_or_default();

    let mut dirty = false;
    if store.profiles.is_empty() {
        let ts = now_ms();
        store.profiles.push(AgentProfileMeta {
            id: DEFAULT_PROFILE_ID.to_string(),
            name: "Default Agent".to_string(),
            description: "Shared coding partner across all models".to_string(),
            auto_learn_skills: true,
            created_at: ts,
            updated_at: ts,
        });
        store.active_profile_id = DEFAULT_PROFILE_ID.to_string();
        dirty = true;
    }

    if store.active_profile_id.is_empty()
        || !store.profiles.iter().any(|p| p.id == store.active_profile_id)
    {
        store.active_profile_id = store.profiles[0].id.clone();
        dirty = true;
    }

    let def_dir = profile_dir(paths, &store.active_profile_id);
    if !def_dir.exists() {
        let _ = fs::create_dir_all(def_dir.join("skills"));
        let _ = atomic_write(&profile_soul_file(paths, &store.active_profile_id), DEFAULT_SOUL_MD.as_bytes(), 0o600);
        let _ = atomic_write(&profile_agents_file(paths, &store.active_profile_id), DEFAULT_AGENTS_MD.as_bytes(), 0o600);
    }

    if dirty {
        let _ = save_profiles_store(paths, &store);
    }
    store
}

fn save_profiles_store(paths: &DaemonPaths, store: &ProfilesStore) -> Result<(), String> {
    let _ = fs::create_dir_all(profiles_root(paths));
    let raw = serde_json::to_string_pretty(store).map_err(|e| e.to_string())?;
    atomic_write(&profiles_store_file(paths), raw.as_bytes(), 0o600)
        .map_err(|e| format!("Failed saving profiles store: {e}"))
}

pub fn load_profile_memories(paths: &DaemonPaths, profile_id: &str) -> Vec<ProfileMemoryItem> {
    fs::read_to_string(profile_memories_file(paths, profile_id))
        .ok()
        .and_then(|s| serde_json::from_str(&s).ok())
        .unwrap_or_default()
}

fn save_profile_memories(
    paths: &DaemonPaths,
    profile_id: &str,
    items: &[ProfileMemoryItem],
) -> Result<(), String> {
    let dir = profile_dir(paths, profile_id);
    fs::create_dir_all(&dir).map_err(|e| e.to_string())?;
    let raw = serde_json::to_string_pretty(items).map_err(|e| e.to_string())?;
    atomic_write(&profile_memories_file(paths, profile_id), raw.as_bytes(), 0o600)
        .map_err(|e| format!("Failed saving profile memories: {e}"))?;

    let mut md = String::from("# MEMORY.md\n\n");
    for item in items.iter().filter(|i| i.enabled) {
        md.push_str("- ");
        md.push_str(item.content.trim());
        md.push('\n');
    }
    let _ = atomic_write(&profile_memory_md_file(paths, profile_id), md.as_bytes(), 0o600);
    Ok(())
}

pub fn load_profile_skills(paths: &DaemonPaths, profile_id: &str) -> Vec<ProfileSkillItem> {
    let dir = profile_skills_dir(paths, profile_id);
    let Ok(entries) = fs::read_dir(&dir) else {
        return Vec::new();
    };
    let mut out = Vec::new();
    for entry in entries.flatten() {
        let p = entry.path();
        if !p.is_dir() {
            continue;
        }
        let slug = entry.file_name().to_string_lossy().to_string();
        let skill_md = p.join("SKILL.md");
        let Ok(raw) = fs::read_to_string(&skill_md) else {
            continue;
        };
        out.push(parse_skill_md(&slug, &raw));
    }
    out.sort_by(|a, b| a.name.to_lowercase().cmp(&b.name.to_lowercase()));
    out
}

fn parse_skill_md(slug: &str, raw: &str) -> ProfileSkillItem {
    let mut name = slug.replace('-', " ");
    let mut description = String::new();
    let mut enabled = true;
    let mut learned_from = String::new();
    let mut created_at = 0i64;
    let mut updated_at = 0i64;
    let mut body = raw.to_string();

    if let Some(rest) = raw.strip_prefix("---\n") {
        if let Some(end_idx) = rest.find("\n---") {
            let header = &rest[..end_idx];
            body = rest[end_idx + 4..].trim_start_matches('\n').to_string();
            for line in header.lines() {
                if let Some((k, v)) = line.split_once(':') {
                    let key = k.trim().to_ascii_lowercase();
                    let val = v.trim().trim_matches('"').trim_matches('\'').to_string();
                    match key.as_str() {
                        "name" if !val.is_empty() => name = val,
                        "description" => description = val,
                        "enabled" => enabled = !val.eq_ignore_ascii_case("false"),
                        "learned_from" => learned_from = val,
                        "created_at" => created_at = val.parse().unwrap_or(0),
                        "updated_at" => updated_at = val.parse().unwrap_or(0),
                        _ => {}
                    }
                }
            }
        }
    }

    ProfileSkillItem {
        slug: slug.to_string(),
        name,
        description,
        content: body.trim().to_string(),
        enabled,
        learned_from,
        created_at,
        updated_at,
    }
}

fn format_skill_md(skill: &ProfileSkillItem) -> String {
    let clean_name = skill.name.replace('\n', " ").replace('"', "'");
    let clean_desc = skill.description.replace('\n', " ").replace('"', "'");
    let clean_from = skill.learned_from.replace('\n', " ").replace('"', "'");
    format!(
        "---\nname: \"{clean_name}\"\ndescription: \"{clean_desc}\"\nenabled: {}\nlearned_from: \"{clean_from}\"\ncreated_at: {}\nupdated_at: {}\n---\n\n{}\n",
        skill.enabled,
        skill.created_at,
        skill.updated_at,
        skill.content.trim()
    )
}

pub fn load_profile_detail(paths: &DaemonPaths, profile_id: &str) -> Result<AgentProfileDetail, String> {
    let store = ensure_profiles_store(paths);
    let meta = store
        .profiles
        .iter()
        .find(|p| p.id == profile_id)
        .cloned()
        .ok_or_else(|| "Agent profile not found".to_string())?;
    let soul = fs::read_to_string(profile_soul_file(paths, &meta.id)).unwrap_or_default();
    let agents = fs::read_to_string(profile_agents_file(paths, &meta.id)).unwrap_or_default();
    let memories = load_profile_memories(paths, &meta.id);
    let skills = load_profile_skills(paths, &meta.id);
    Ok(AgentProfileDetail {
        id: meta.id,
        name: meta.name,
        description: meta.description,
        auto_learn_skills: meta.auto_learn_skills,
        soul,
        agents,
        memories,
        skills,
    })
}

pub fn build_profiles_overview(paths: &DaemonPaths) -> ProfilesOverview {
    let store = ensure_profiles_store(paths);
    let profiles: Vec<AgentProfileSummary> = store
        .profiles
        .iter()
        .map(|p| AgentProfileSummary {
            id: p.id.clone(),
            name: p.name.clone(),
            description: p.description.clone(),
            auto_learn_skills: p.auto_learn_skills,
            active: p.id == store.active_profile_id,
            memories_count: load_profile_memories(paths, &p.id).len(),
            skills_count: load_profile_skills(paths, &p.id).len(),
            created_at: p.created_at,
            updated_at: p.updated_at,
        })
        .collect();
    let active = load_profile_detail(paths, &store.active_profile_id).unwrap_or_else(|_| {
        AgentProfileDetail {
            id: DEFAULT_PROFILE_ID.to_string(),
            name: "Default Agent".to_string(),
            description: String::new(),
            auto_learn_skills: true,
            soul: String::new(),
            agents: String::new(),
            memories: Vec::new(),
            skills: Vec::new(),
        }
    });
    let pending_skills = load_pending_skills(paths);
    ProfilesOverview {
        active_profile_id: store.active_profile_id,
        profiles,
        active,
        pending_skills,
    }
}

pub fn active_profile_meta(paths: &DaemonPaths) -> AgentProfileMeta {
    let store = ensure_profiles_store(paths);
    store
        .profiles
        .into_iter()
        .find(|p| p.id == store.active_profile_id)
        .unwrap_or_else(|| AgentProfileMeta {
            id: DEFAULT_PROFILE_ID.to_string(),
            name: "Default Agent".to_string(),
            description: String::new(),
            auto_learn_skills: true,
            created_at: 0,
            updated_at: 0,
        })
}

pub fn create_profile(
    paths: &DaemonPaths,
    name: &str,
    description: &str,
    auto_learn_skills: bool,
    soul: Option<&str>,
    agents: Option<&str>,
) -> Result<AgentProfileDetail, String> {
    let clean_name = name.trim();
    if clean_name.is_empty() {
        return Err("Profile name is required".to_string());
    }
    let mut store = ensure_profiles_store(paths);
    let base_slug = sanitize_slug(clean_name);
    let mut id = base_slug.clone();
    let mut n = 2usize;
    while store.profiles.iter().any(|p| p.id == id) {
        id = format!("{base_slug}-{n}");
        n += 1;
    }

    let ts = now_ms();
    store.profiles.push(AgentProfileMeta {
        id: id.clone(),
        name: clean_name.to_string(),
        description: description.trim().to_string(),
        auto_learn_skills,
        created_at: ts,
        updated_at: ts,
    });
    store.active_profile_id = id.clone();
    save_profiles_store(paths, &store)?;

    let dir = profile_dir(paths, &id);
    fs::create_dir_all(dir.join("skills")).map_err(|e| e.to_string())?;
    let soul_text = soul.unwrap_or(DEFAULT_SOUL_MD);
    let agents_text = agents.unwrap_or(DEFAULT_AGENTS_MD);
    let _ = atomic_write(&profile_soul_file(paths, &id), soul_text.as_bytes(), 0o600);
    let _ = atomic_write(&profile_agents_file(paths, &id), agents_text.as_bytes(), 0o600);

    load_profile_detail(paths, &id)
}

pub fn update_profile_meta(
    paths: &DaemonPaths,
    profile_id: &str,
    name: Option<&str>,
    description: Option<&str>,
    auto_learn_skills: Option<bool>,
) -> Result<AgentProfileDetail, String> {
    let mut store = ensure_profiles_store(paths);
    let meta = store
        .profiles
        .iter_mut()
        .find(|p| p.id == profile_id)
        .ok_or_else(|| "Agent profile not found".to_string())?;
    if let Some(n) = name {
        let c = n.trim();
        if !c.is_empty() {
            meta.name = c.to_string();
        }
    }
    if let Some(d) = description {
        meta.description = d.trim().to_string();
    }
    if let Some(al) = auto_learn_skills {
        meta.auto_learn_skills = al;
    }
    meta.updated_at = now_ms();
    save_profiles_store(paths, &store)?;
    load_profile_detail(paths, profile_id)
}

pub fn activate_profile(paths: &DaemonPaths, profile_id: &str) -> Result<ProfilesOverview, String> {
    let mut store = ensure_profiles_store(paths);
    if !store.profiles.iter().any(|p| p.id == profile_id) {
        return Err("Agent profile not found".to_string());
    }
    store.active_profile_id = profile_id.to_string();
    save_profiles_store(paths, &store)?;
    Ok(build_profiles_overview(paths))
}

pub fn delete_profile(paths: &DaemonPaths, profile_id: &str) -> Result<ProfilesOverview, String> {
    let mut store = ensure_profiles_store(paths);
    if store.profiles.len() <= 1 {
        return Err("Cannot delete the last remaining agent profile".to_string());
    }
    let before = store.profiles.len();
    store.profiles.retain(|p| p.id != profile_id);
    if store.profiles.len() == before {
        return Err("Agent profile not found".to_string());
    }
    if store.active_profile_id == profile_id {
        store.active_profile_id = store.profiles[0].id.clone();
    }
    save_profiles_store(paths, &store)?;
    let _ = fs::remove_dir_all(profile_dir(paths, profile_id));
    let mut pending = load_pending_skills(paths);
    pending.retain(|p| p.profile_id != profile_id);
    let _ = save_pending_skills(paths, &pending);
    Ok(build_profiles_overview(paths))
}

pub fn save_profile_file(
    paths: &DaemonPaths,
    profile_id: &str,
    target: &str,
    content: &str,
) -> Result<AgentProfileDetail, String> {
    let store = ensure_profiles_store(paths);
    if !store.profiles.iter().any(|p| p.id == profile_id) {
        return Err("Agent profile not found".to_string());
    }
    let dir = profile_dir(paths, profile_id);
    fs::create_dir_all(&dir).map_err(|e| e.to_string())?;
    let path = match target.trim().to_ascii_lowercase().as_str() {
        "soul" | "soul.md" => profile_soul_file(paths, profile_id),
        "agents" | "agents.md" => profile_agents_file(paths, profile_id),
        _ => return Err("Target must be 'soul' or 'agents'".to_string()),
    };
    atomic_write(&path, content.as_bytes(), 0o600)
        .map_err(|e| format!("Failed saving {target}: {e}"))?;
    let _ = update_profile_meta(paths, profile_id, None, None, None);
    load_profile_detail(paths, profile_id)
}

pub fn add_profile_memory(
    paths: &DaemonPaths,
    profile_id: &str,
    content: &str,
) -> Result<AgentProfileDetail, String> {
    let clean = content.trim();
    if clean.is_empty() {
        return Err("Memory content cannot be empty".to_string());
    }
    let store = ensure_profiles_store(paths);
    if !store.profiles.iter().any(|p| p.id == profile_id) {
        return Err("Agent profile not found".to_string());
    }
    let mut items = load_profile_memories(paths, profile_id);
    if !items.iter().any(|i| i.content.eq_ignore_ascii_case(clean)) {
        items.insert(
            0,
            ProfileMemoryItem {
                id: format!("pm-{}", &uuid::Uuid::new_v4().to_string()[..8]),
                content: clean.to_string(),
                enabled: true,
                created_at: now_ms(),
            },
        );
        save_profile_memories(paths, profile_id, &items)?;
    }
    load_profile_detail(paths, profile_id)
}

pub fn update_profile_memory(
    paths: &DaemonPaths,
    profile_id: &str,
    memory_id: &str,
    content: Option<&str>,
    enabled: Option<bool>,
) -> Result<AgentProfileDetail, String> {
    let mut items = load_profile_memories(paths, profile_id);
    let item = items
        .iter_mut()
        .find(|i| i.id == memory_id)
        .ok_or_else(|| "Memory item not found".to_string())?;
    if let Some(c) = content {
        let clean = c.trim();
        if clean.is_empty() {
            return Err("Memory content cannot be empty".to_string());
        }
        item.content = clean.to_string();
    }
    if let Some(en) = enabled {
        item.enabled = en;
    }
    save_profile_memories(paths, profile_id, &items)?;
    load_profile_detail(paths, profile_id)
}

pub fn delete_profile_memory(
    paths: &DaemonPaths,
    profile_id: &str,
    memory_id: &str,
) -> Result<AgentProfileDetail, String> {
    let mut items = load_profile_memories(paths, profile_id);
    items.retain(|i| i.id != memory_id);
    save_profile_memories(paths, profile_id, &items)?;
    load_profile_detail(paths, profile_id)
}

pub fn upsert_profile_skill(
    paths: &DaemonPaths,
    profile_id: &str,
    slug: Option<&str>,
    name: &str,
    description: &str,
    content: &str,
    enabled: Option<bool>,
    learned_from: &str,
) -> Result<AgentProfileDetail, String> {
    let clean_name = name.trim();
    if clean_name.is_empty() {
        return Err("Skill name is required".to_string());
    }
    let clean_content = content.trim();
    if clean_content.is_empty() {
        return Err("Skill instructions cannot be empty".to_string());
    }
    let store = ensure_profiles_store(paths);
    if !store.profiles.iter().any(|p| p.id == profile_id) {
        return Err("Agent profile not found".to_string());
    }
    let final_slug = slug
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .map(sanitize_slug)
        .unwrap_or_else(|| sanitize_slug(clean_name));
    let skill_dir = profile_skills_dir(paths, profile_id).join(&final_slug);
    fs::create_dir_all(&skill_dir).map_err(|e| e.to_string())?;
    let ts = now_ms();
    let existing = fs::read_to_string(skill_dir.join("SKILL.md"))
        .ok()
        .map(|raw| parse_skill_md(&final_slug, &raw));
    let item = ProfileSkillItem {
        slug: final_slug,
        name: clean_name.to_string(),
        description: description.trim().to_string(),
        content: clean_content.to_string(),
        enabled: enabled
            .or_else(|| existing.as_ref().map(|e| e.enabled))
            .unwrap_or(true),
        learned_from: if learned_from.trim().is_empty() {
            existing.as_ref().map(|e| e.learned_from.clone()).unwrap_or_default()
        } else {
            learned_from.trim().to_string()
        },
        created_at: existing.map(|e| e.created_at).filter(|&t| t > 0).unwrap_or(ts),
        updated_at: ts,
    };
    atomic_write(&skill_dir.join("SKILL.md"), format_skill_md(&item).as_bytes(), 0o600)
        .map_err(|e| format!("Failed saving skill: {e}"))?;
    load_profile_detail(paths, profile_id)
}

pub fn toggle_profile_skill(
    paths: &DaemonPaths,
    profile_id: &str,
    slug: &str,
    enabled: bool,
) -> Result<AgentProfileDetail, String> {
    let clean_slug = sanitize_slug(slug);
    let path = profile_skills_dir(paths, profile_id).join(&clean_slug).join("SKILL.md");
    let raw = fs::read_to_string(&path).map_err(|_| "Skill not found".to_string())?;
    let mut item = parse_skill_md(&clean_slug, &raw);
    item.enabled = enabled;
    item.updated_at = now_ms();
    atomic_write(&path, format_skill_md(&item).as_bytes(), 0o600)
        .map_err(|e| format!("Failed updating skill: {e}"))?;
    load_profile_detail(paths, profile_id)
}

pub fn delete_profile_skill(
    paths: &DaemonPaths,
    profile_id: &str,
    slug: &str,
) -> Result<AgentProfileDetail, String> {
    let dir = profile_skills_dir(paths, profile_id).join(sanitize_slug(slug));
    if dir.exists() {
        fs::remove_dir_all(&dir).map_err(|e| format!("Failed removing skill: {e}"))?;
    }
    load_profile_detail(paths, profile_id)
}

// ---------------------------------------------------------------------------
// Pending Self-Learned Skill Proposals (User Approval Required!)
// ---------------------------------------------------------------------------

pub fn load_pending_skills(paths: &DaemonPaths) -> Vec<PendingSkillProposal> {
    fs::read_to_string(pending_skills_file(paths))
        .ok()
        .and_then(|s| serde_json::from_str(&s).ok())
        .unwrap_or_default()
}

fn save_pending_skills(paths: &DaemonPaths, list: &[PendingSkillProposal]) -> Result<(), String> {
    let _ = fs::create_dir_all(profiles_root(paths));
    let raw = serde_json::to_string_pretty(list).map_err(|e| e.to_string())?;
    atomic_write(&pending_skills_file(paths), raw.as_bytes(), 0o600)
        .map_err(|e| format!("Failed saving pending skills: {e}"))
}

pub fn queue_skill_proposal(
    paths: &DaemonPaths,
    session_id: &str,
    name: &str,
    description: &str,
    content: &str,
) -> Result<Option<PendingSkillProposal>, String> {
    let clean_name = name.trim();
    let clean_desc = description.trim();
    let clean_body = content.trim();
    if clean_name.is_empty() || clean_body.is_empty() {
        return Ok(None);
    }
    let active = active_profile_meta(paths);
    if !active.auto_learn_skills {
        return Ok(None);
    }
    let slug = sanitize_slug(clean_name);

    // Avoid duplicate proposals for already installed or already queued skills
    let installed = load_profile_skills(paths, &active.id);
    if installed.iter().any(|s| s.slug == slug) {
        return Ok(None);
    }
    let mut pending = load_pending_skills(paths);
    if pending.iter().any(|p| p.profile_id == active.id && p.slug == slug) {
        return Ok(None);
    }

    let proposal = PendingSkillProposal {
        id: format!("skp-{}", &uuid::Uuid::new_v4().to_string()[..10]),
        profile_id: active.id.clone(),
        profile_name: active.name.clone(),
        session_id: session_id.to_string(),
        slug,
        name: clean_name.chars().take(80).collect(),
        description: if clean_desc.is_empty() {
            clean_body.lines().next().unwrap_or(clean_name).chars().take(200).collect()
        } else {
            clean_desc.chars().take(240).collect()
        },
        content: clean_body.chars().take(8000).collect(),
        created_at: now_ms(),
    };
    pending.insert(0, proposal.clone());
    pending.truncate(20);
    save_pending_skills(paths, &pending)?;
    Ok(Some(proposal))
}

pub fn approve_pending_skill(paths: &DaemonPaths, proposal_id: &str) -> Result<ProfilesOverview, String> {
    let mut pending = load_pending_skills(paths);
    let idx = pending
        .iter()
        .position(|p| p.id == proposal_id)
        .ok_or_else(|| "Pending skill proposal not found".to_string())?;
    let prop = pending.remove(idx);
    let target_profile = {
        let store = ensure_profiles_store(paths);
        if store.profiles.iter().any(|p| p.id == prop.profile_id) {
            prop.profile_id.clone()
        } else {
            store.active_profile_id
        }
    };
    upsert_profile_skill(
        paths,
        &target_profile,
        Some(&prop.slug),
        &prop.name,
        &prop.description,
        &prop.content,
        Some(true),
        &format!("session:{}", prop.session_id),
    )?;
    save_pending_skills(paths, &pending)?;
    Ok(build_profiles_overview(paths))
}

pub fn dismiss_pending_skill(paths: &DaemonPaths, proposal_id: &str) -> Result<ProfilesOverview, String> {
    let mut pending = load_pending_skills(paths);
    pending.retain(|p| p.id != proposal_id);
    save_pending_skills(paths, &pending)?;
    Ok(build_profiles_overview(paths))
}

/// Extracts `<skill_proposal name="..." description="...">...</skill_proposal>` tags from any
/// assistant reply (Custom Provider, Agy, or OpenCode Infinite), strips them cleanly from visible
/// text, and queues them for user approval.
pub fn extract_skill_proposals_from_text(
    paths: &DaemonPaths,
    session_id: &str,
    raw: &str,
) -> (String, Vec<PendingSkillProposal>) {
    if !raw.contains("<skill_proposal") {
        return (raw.to_string(), Vec::new());
    }
    let mut cleaned = String::with_capacity(raw.len());
    let mut created = Vec::new();
    let mut rest = raw;

    while let Some(start) = rest.find("<skill_proposal") {
        cleaned.push_str(&rest[..start]);
        let after_open = &rest[start..];
        let Some(gt_idx) = after_open.find('>') else {
            cleaned.push_str(after_open);
            rest = "";
            break;
        };
        let open_tag = &after_open[..gt_idx];
        let after_gt = &after_open[gt_idx + 1..];
        let Some(close_idx) = after_gt.find("</skill_proposal>") else {
            cleaned.push_str(after_open);
            rest = "";
            break;
        };
        let body = after_gt[..close_idx].trim();
        let name = extract_xml_attr(open_tag, "name").unwrap_or_default();
        let desc = extract_xml_attr(open_tag, "description").unwrap_or_default();
        if let Ok(Some(prop)) = queue_skill_proposal(paths, session_id, &name, &desc, body) {
            created.push(prop);
        }
        rest = &after_gt[close_idx + "</skill_proposal>".len()..];
    }
    cleaned.push_str(rest);
    (cleaned.trim_end().to_string(), created)
}

fn extract_xml_attr(tag: &str, attr: &str) -> Option<String> {
    for quote in ['"', '\''] {
        let needle = format!("{attr}={quote}");
        if let Some(pos) = tag.find(&needle) {
            let after = &tag[pos + needle.len()..];
            if let Some(end) = after.find(quote) {
                return Some(after[..end].trim().to_string());
            }
        }
    }
    None
}

// ---------------------------------------------------------------------------
// Unified Prompt Block (Shared Across Custom Provider, Agy ACP, & OpenCode!)
// ---------------------------------------------------------------------------

pub fn build_profile_prompt_block(paths: &DaemonPaths, user_text: &str) -> String {
    let store = ensure_profiles_store(paths);
    let Ok(detail) = load_profile_detail(paths, &store.active_profile_id) else {
        return String::new();
    };
    let mut out = String::new();
    out.push_str(&format!("\n## Active Agent Profile: {}\n", detail.name));
    if !detail.soul.trim().is_empty() {
        let clipped: String = detail.soul.trim().chars().take(4500).collect();
        out.push_str(&format!("\n### Profile Persona (SOUL.md)\n{clipped}\n"));
    }
    if !detail.agents.trim().is_empty() {
        let clipped: String = detail.agents.trim().chars().take(4500).collect();
        out.push_str(&format!("\n### Profile Operating Rules (AGENTS.md)\n{clipped}\n"));
    }
    let enabled_mems: Vec<&ProfileMemoryItem> =
        detail.memories.iter().filter(|m| m.enabled).collect();
    if !enabled_mems.is_empty() {
        out.push_str("\n### Profile Memory\n");
        for m in enabled_mems.into_iter().take(24) {
            out.push_str(&format!("- {}\n", m.content.trim()));
        }
    }
    let enabled_skills: Vec<&ProfileSkillItem> =
        detail.skills.iter().filter(|s| s.enabled).collect();
    if !enabled_skills.is_empty() {
        let low_q = user_text.to_ascii_lowercase();
        let mut matched_slugs = BTreeSet::new();
        out.push_str("\n### Profile Skills\n");
        for sk in &enabled_skills {
            out.push_str(&format!("- **{}** (`{}`): {}\n", sk.name, sk.slug, sk.description));
            let name_hit = low_q.contains(&sk.name.to_ascii_lowercase())
                || low_q.contains(&sk.slug.replace('-', " "));
            let word_hit = sk
                .description
                .split_whitespace()
                .filter(|w| w.len() >= 5)
                .take(8)
                .any(|w| low_q.contains(&w.to_ascii_lowercase()));
            if name_hit || word_hit || enabled_skills.len() <= 3 {
                matched_slugs.insert(sk.slug.clone());
            }
        }
        for sk in enabled_skills.iter().filter(|s| matched_slugs.contains(&s.slug)).take(3) {
            let body: String = sk.content.chars().take(2000).collect();
            out.push_str(&format!("\n#### Skill: {}\n{}\n", sk.name, body));
        }
    }
    if detail.auto_learn_skills {
        out.push_str(
            "\n### Self-Learning Skills (Approval-Gated)\n\
When you discover a non-trivial reusable workflow, tricky debugging solution, build/deploy fix, or project convention worth keeping as a reusable skill for future sessions, propose it for the user's approval (do NOT silently claim it is saved):\n\
- If the `propose_skill` tool is available, call `propose_skill(name, description, content)`.\n\
- Otherwise (or in any backend), append a single hidden block at the very end of your reply:\n\
`<skill_proposal name=\"Short Skill Name\" description=\"One-line explanation of what this skill teaches and when to apply it\">Concise step-by-step reusable markdown instructions...</skill_proposal>`\n\
Only propose genuinely valuable reusable patterns — never spam trivial one-liners.\n",
        );
    }
    out
}

pub fn list_active_profile_skill_items(paths: &DaemonPaths) -> Vec<crate::ecosystem::SkillItem> {
    let store = ensure_profiles_store(paths);
    let pid = store.active_profile_id;
    let dir = profile_skills_dir(paths, &pid);
    load_profile_skills(paths, &pid)
        .into_iter()
        .filter(|s| s.enabled)
        .map(|s| crate::ecosystem::SkillItem {
            name: s.name,
            description: s.description,
            source: format!("profile:{pid}"),
            path: dir.join(&s.slug).join("SKILL.md").to_string_lossy().to_string(),
        })
        .collect()
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn profile_crud_and_skill_proposal_approval_roundtrip() {
        let dir = std::env::temp_dir().join(format!("sevensins-prof-{}", uuid::Uuid::new_v4()));
        let paths = DaemonPaths::for_test(&dir);
        paths.ensure_dirs().unwrap();

        let ov = build_profiles_overview(&paths);
        assert_eq!(ov.active_profile_id, DEFAULT_PROFILE_ID);
        assert_eq!(ov.profiles.len(), 1);
        assert!(ov.active.soul.contains("SOUL.md"));

        let created = create_profile(&paths, "Rust Architect", "Systems specialist", true, None, None).unwrap();
        assert_eq!(created.name, "Rust Architect");
        let after_mem = add_profile_memory(&paths, &created.id, "Prefer zero-copy parsers").unwrap();
        assert_eq!(after_mem.memories.len(), 1);

        let reply = "Fixed the build cleanly.\n\n<skill_proposal name=\"Gradle CI Cache Fix\" description=\"Avoid stale R.jar cache errors in GitHub Actions\">Run --rerun-tasks when resource IDs collide.</skill_proposal>";
        let (clean, proposals) = extract_skill_proposals_from_text(&paths, "sess-1", reply);
        assert_eq!(clean, "Fixed the build cleanly.");
        assert_eq!(proposals.len(), 1);
        assert_eq!(proposals[0].name, "Gradle CI Cache Fix");

        let ov2 = approve_pending_skill(&paths, &proposals[0].id).unwrap();
        assert!(ov2.pending_skills.is_empty());
        assert_eq!(ov2.active.skills.len(), 1);
        assert_eq!(ov2.active.skills[0].slug, "gradle-ci-cache-fix");

        let block = build_profile_prompt_block(&paths, "help me with gradle ci cache");
        assert!(block.contains("Rust Architect"));
        assert!(block.contains("Prefer zero-copy parsers"));
        assert!(block.contains("Gradle CI Cache Fix"));

        // Verify native toggle disabled excludes memory and skill from prompt
        let mem_id = after_mem.memories[0].id.clone();
        let toggled_mem = update_profile_memory(&paths, &created.id, &mem_id, Some("Edited mem"), Some(false)).unwrap();
        assert!(!toggled_mem.memories[0].enabled);
        let toggled_sk = toggle_profile_skill(&paths, &created.id, "gradle-ci-cache-fix", false).unwrap();
        assert!(!toggled_sk.skills[0].enabled);
        let block2 = build_profile_prompt_block(&paths, "help me with gradle ci cache");
        assert!(!block2.contains("Edited mem"));
        assert!(!block2.contains("Gradle CI Cache Fix"));

        let _ = fs::remove_dir_all(dir);
    }
}
