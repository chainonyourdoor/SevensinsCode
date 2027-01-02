use crate::engine::goal::GoalSummary;
use serde::{Deserialize, Serialize};
use serde_json::Value;

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct AttachmentRef {
    pub id: String,
    pub name: String,
    #[serde(default)]
    pub saved_name: String,
    pub path: String,
    pub mime_type: String,
    #[serde(default)]
    pub size: u64,
    #[serde(default)]
    pub kind: String,
    #[serde(default)]
    pub preview_url: Option<String>,
    /// Optional downscaled copy sent inline to AI models while `path` stays original HD.
    #[serde(default)]
    pub model_path: Option<String>,
    #[serde(default)]
    pub model_mime_type: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct ToolCallState {
    pub tool_call_id: String,
    pub name: String,
    pub title: String,
    pub status: String,
    pub kind: String,
    pub raw_input: String,
    pub raw_output: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct PlanEntry {
    pub content: String,
    pub status: String,
    #[serde(default)]
    pub priority: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct ChatMessage {
    pub id: String,
    pub role: String,
    pub text: String,
    #[serde(default)]
    pub thought: String,
    #[serde(default)]
    pub attachments: Vec<AttachmentRef>,
    #[serde(default)]
    pub tools: Vec<ToolCallState>,
    #[serde(default)]
    pub plan: Vec<PlanEntry>,
    #[serde(default)]
    pub streaming: bool,
    pub timestamp: i64,
    #[serde(default)]
    pub error: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct PermissionOption {
    pub option_id: String,
    pub name: String,
    #[serde(default)]
    pub kind: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct PendingPermission {
    pub rpc_id: Value,
    pub rpc_id_str: String,
    pub session_id: String,
    pub tool_title: String,
    pub tool_name: String,
    pub tool_detail: String,
    pub options: Vec<PermissionOption>,
    pub created_at: i64,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct SessionSummary {
    pub session_id: String,
    pub title: String,
    pub cwd: String,
    pub updated_at: i64,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct ContextUsage {
    pub used: u64,
    pub size: u64,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct HubStateSnapshot {
    pub ready: bool,
    pub busy: bool,
    pub daemon_version: String,
    pub session_id: Option<String>,
    pub cwd: String,
    pub title: String,
    pub messages: Vec<ChatMessage>,
    pub sessions: Vec<SessionSummary>,
    pub config_options: Vec<Value>,
    pub available_commands: Vec<Value>,
    pub context_usage: Option<ContextUsage>,
    pub auto_approve: bool,
    pub pending_permissions: Vec<PendingPermission>,
    pub last_error: Option<String>,
    #[serde(default)]
    pub active_goal: Option<GoalSummary>,
    #[serde(default)]
    pub queue_count: usize,
    #[serde(default)]
    pub device_bridge_connected: bool,
    #[serde(default)]
    pub active_profile_name: String,
    #[serde(default)]
    pub pending_skills: Vec<crate::profiles::PendingSkillProposal>,
}
