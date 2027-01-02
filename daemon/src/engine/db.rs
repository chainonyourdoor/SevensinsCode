//! SQLite WAL persistence for the Sevensins Native Agent Engine.
//!
//! Stores sessions, messages, durable gzip file checkpoints, structured
//! universal memories, persistent prompt queues, and per-turn LLM usage.

use crate::engine::llm::LlmMessage;
use crate::types::{AttachmentRef, ChatMessage, ContextUsage, PlanEntry, SessionSummary, ToolCallState};
use flate2::read::GzDecoder;
use flate2::write::GzEncoder;
use flate2::Compression;
use rusqlite::{params, Connection, OptionalExtension};
use serde::{Deserialize, Serialize};
use sha2::{Digest, Sha256};
use std::collections::HashMap;
use std::io::{Read, Write};
use std::path::Path;
use std::sync::Mutex;

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct NativeSessionRecord {
    pub id: String,
    pub title: String,
    pub cwd: String,
    pub model_ref: String,
    #[serde(default)]
    pub plan_model_ref: String,
    #[serde(default)]
    pub subagent_model_ref: String,
    pub mode: String,
    pub thought_level: String,
    pub permission_mode: String,
    pub summary: String,
    pub pinned_instructions: String,
    pub auto_compact_tokens: Option<u64>,
    pub context_used: u64,
    pub context_size: u64,
    pub total_input_tokens: u64,
    pub total_output_tokens: u64,
    pub total_cache_read: u64,
    pub created_at: i64,
    pub updated_at: i64,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct GoalRecord {
    pub id: String,
    pub session_id: String,
    pub objective: String,
    pub verify_command: String,
    pub max_turns: u32,
    pub turns_used: u32,
    pub max_tokens: u64,
    pub tokens_used: u64,
    pub max_minutes: u32,
    pub keep_improving: bool,
    pub status: String, // running | waiting_quota | paused | completed | failed | stopped
    pub wait_until_ms: Option<i64>,
    pub wait_attempt: u32,
    pub last_check_output: String,
    pub started_at: i64,
    pub updated_at: i64,
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
pub struct UsageSummary {
    pub turns: u64,
    pub input_tokens: u64,
    pub output_tokens: u64,
    pub cache_read_tokens: u64,
    pub total_duration_ms: u64,
    pub avg_first_token_ms: u64,
    pub avg_tokens_per_sec: f64,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct AutomationRecord {
    pub id: String,
    pub name: String,
    pub prompt: String,
    pub cwd: String,
    pub session_id: String,
    pub schedule_kind: String,
    pub schedule_value: String,
    pub quiet_start_hour: Option<u32>,
    pub quiet_end_hour: Option<u32>,
    pub enabled: bool,
    pub run_count: u32,
    pub last_run_at: Option<i64>,
    pub next_run_at: i64,
    pub last_status: String,
    pub last_output: String,
    pub created_at: i64,
}

impl NativeSessionRecord {
    pub fn to_summary(&self) -> SessionSummary {
        SessionSummary {
            session_id: self.id.clone(),
            title: if self.title.trim().is_empty() {
                "New chat".to_string()
            } else {
                self.title.clone()
            },
            cwd: self.cwd.clone(),
            updated_at: self.updated_at,
        }
    }

    pub fn context_usage(&self) -> Option<ContextUsage> {
        if self.context_size > 0 {
            Some(ContextUsage {
                used: self.context_used,
                size: self.context_size,
            })
        } else {
            None
        }
    }
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct FileCheckpointMeta {
    pub id: String,
    pub session_id: String,
    pub message_id: String,
    pub tool_call_id: String,
    pub file_path: String,
    pub existed_before: bool,
    pub before_sha256: Option<String>,
    pub after_sha256: Option<String>,
    pub added_lines: u32,
    pub deleted_lines: u32,
    pub created_at: i64,
}

#[derive(Debug, Clone)]
pub struct FileCheckpointBlob {
    pub meta: FileCheckpointMeta,
    pub before_bytes: Option<Vec<u8>>,
    pub after_bytes: Option<Vec<u8>>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct StructuredMemory {
    pub id: String,
    pub folder: String,
    pub scope: String, // "global" | "project"
    pub project_cwd: String,
    pub content: String,
    pub triggers: Vec<String>,
    pub only_when_triggered: bool,
    pub pinned: bool,
    pub created_at: i64,
    pub updated_at: i64,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct QueuedPromptItem {
    pub id: String,
    pub session_id: String,
    pub text: String,
    pub attachments: Vec<AttachmentRef>,
    pub steer_mode: String, // "steer" | "after_task"
    pub created_at: i64,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct UsageEntry {
    pub session_id: String,
    pub provider_id: String,
    pub model_id: String,
    pub input_tokens: u64,
    pub output_tokens: u64,
    pub cache_read_tokens: u64,
    pub duration_ms: u64,
    pub first_token_ms: u64,
    pub status: String,
    pub created_at: i64,
}

pub struct EngineDb {
    conn: Mutex<Connection>,
}

impl EngineDb {
    pub fn open(path: &Path) -> Result<Self, String> {
        if let Some(parent) = path.parent() {
            std::fs::create_dir_all(parent)
                .map_err(|e| format!("Failed creating engine DB directory: {e}"))?;
        }
        let conn = Connection::open(path)
            .map_err(|e| format!("Failed opening engine SQLite DB: {e}"))?;
        conn.pragma_update(None, "journal_mode", "WAL")
            .map_err(|e| format!("Failed setting WAL mode: {e}"))?;
        conn.pragma_update(None, "foreign_keys", "ON")
            .map_err(|e| format!("Failed enabling foreign_keys: {e}"))?;
        conn.pragma_update(None, "synchronous", "NORMAL")
            .map_err(|e| format!("Failed setting synchronous mode: {e}"))?;
        conn.busy_timeout(std::time::Duration::from_secs(5))
            .map_err(|e| format!("Failed setting busy timeout: {e}"))?;

        let db = Self {
            conn: Mutex::new(conn),
        };
        db.migrate()?;
        Ok(db)
    }

    fn migrate(&self) -> Result<(), String> {
        let conn = self.conn.lock().map_err(|_| "DB lock poisoned".to_string())?;
        conn.execute_batch(
            r#"
            CREATE TABLE IF NOT EXISTS sessions (
                id TEXT PRIMARY KEY,
                title TEXT NOT NULL DEFAULT '',
                cwd TEXT NOT NULL DEFAULT '',
                model_ref TEXT NOT NULL DEFAULT '',
                plan_model_ref TEXT NOT NULL DEFAULT '',
                subagent_model_ref TEXT NOT NULL DEFAULT '',
                mode TEXT NOT NULL DEFAULT 'code',
                thought_level TEXT NOT NULL DEFAULT 'medium',
                permission_mode TEXT NOT NULL DEFAULT 'confirm_risky',
                summary TEXT NOT NULL DEFAULT '',
                pinned_instructions TEXT NOT NULL DEFAULT '',
                auto_compact_tokens INTEGER,
                context_used INTEGER NOT NULL DEFAULT 0,
                context_size INTEGER NOT NULL DEFAULT 128000,
                total_input_tokens INTEGER NOT NULL DEFAULT 0,
                total_output_tokens INTEGER NOT NULL DEFAULT 0,
                total_cache_read INTEGER NOT NULL DEFAULT 0,
                created_at INTEGER NOT NULL,
                updated_at INTEGER NOT NULL
            );

            CREATE TABLE IF NOT EXISTS messages (
                id TEXT PRIMARY KEY,
                session_id TEXT NOT NULL,
                seq INTEGER NOT NULL,
                role TEXT NOT NULL,
                text TEXT NOT NULL DEFAULT '',
                thought TEXT NOT NULL DEFAULT '',
                attachments_json TEXT NOT NULL DEFAULT '[]',
                tools_json TEXT NOT NULL DEFAULT '[]',
                plan_json TEXT NOT NULL DEFAULT '[]',
                error TEXT,
                timestamp INTEGER NOT NULL,
                FOREIGN KEY (session_id) REFERENCES sessions(id) ON DELETE CASCADE
            );
            CREATE INDEX IF NOT EXISTS idx_messages_session_seq
                ON messages(session_id, seq);

            CREATE TABLE IF NOT EXISTS transcripts (
                message_id TEXT PRIMARY KEY,
                session_id TEXT NOT NULL,
                data_json TEXT NOT NULL,
                FOREIGN KEY (session_id) REFERENCES sessions(id) ON DELETE CASCADE
            );
            CREATE INDEX IF NOT EXISTS idx_transcripts_session
                ON transcripts(session_id);

            CREATE TABLE IF NOT EXISTS compaction_marks (
                session_id TEXT PRIMARY KEY,
                message_id TEXT NOT NULL,
                FOREIGN KEY (session_id) REFERENCES sessions(id) ON DELETE CASCADE
            );

            CREATE TABLE IF NOT EXISTS checkpoints (
                id TEXT PRIMARY KEY,
                session_id TEXT NOT NULL,
                message_id TEXT NOT NULL,
                tool_call_id TEXT NOT NULL,
                file_path TEXT NOT NULL,
                existed_before INTEGER NOT NULL,
                before_gz BLOB,
                before_sha256 TEXT,
                after_gz BLOB,
                after_sha256 TEXT,
                added_lines INTEGER NOT NULL DEFAULT 0,
                deleted_lines INTEGER NOT NULL DEFAULT 0,
                created_at INTEGER NOT NULL,
                FOREIGN KEY (session_id) REFERENCES sessions(id) ON DELETE CASCADE
            );
            CREATE INDEX IF NOT EXISTS idx_checkpoints_session_time
                ON checkpoints(session_id, created_at DESC);

            CREATE TABLE IF NOT EXISTS memories (
                id TEXT PRIMARY KEY,
                folder TEXT NOT NULL DEFAULT 'Fact',
                scope TEXT NOT NULL DEFAULT 'global',
                project_cwd TEXT NOT NULL DEFAULT '',
                content TEXT NOT NULL,
                triggers_json TEXT NOT NULL DEFAULT '[]',
                only_when_triggered INTEGER NOT NULL DEFAULT 0,
                pinned INTEGER NOT NULL DEFAULT 0,
                created_at INTEGER NOT NULL,
                updated_at INTEGER NOT NULL
            );
            CREATE INDEX IF NOT EXISTS idx_memories_scope_cwd
                ON memories(scope, project_cwd);

            CREATE TABLE IF NOT EXISTS queued_prompts (
                id TEXT PRIMARY KEY,
                session_id TEXT NOT NULL,
                text TEXT NOT NULL,
                attachments_json TEXT NOT NULL DEFAULT '[]',
                steer_mode TEXT NOT NULL DEFAULT 'steer',
                created_at INTEGER NOT NULL,
                FOREIGN KEY (session_id) REFERENCES sessions(id) ON DELETE CASCADE
            );
            CREATE INDEX IF NOT EXISTS idx_queue_session_time
                ON queued_prompts(session_id, created_at ASC);

            CREATE TABLE IF NOT EXISTS usage_log (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                session_id TEXT NOT NULL,
                provider_id TEXT NOT NULL,
                model_id TEXT NOT NULL,
                input_tokens INTEGER NOT NULL DEFAULT 0,
                output_tokens INTEGER NOT NULL DEFAULT 0,
                cache_read_tokens INTEGER NOT NULL DEFAULT 0,
                duration_ms INTEGER NOT NULL DEFAULT 0,
                first_token_ms INTEGER NOT NULL DEFAULT 0,
                status TEXT NOT NULL DEFAULT 'ok',
                created_at INTEGER NOT NULL
            );
            CREATE INDEX IF NOT EXISTS idx_usage_session
                ON usage_log(session_id, created_at DESC);

            CREATE TABLE IF NOT EXISTS goals (
                id TEXT PRIMARY KEY,
                session_id TEXT NOT NULL,
                objective TEXT NOT NULL,
                verify_command TEXT NOT NULL DEFAULT '',
                max_turns INTEGER NOT NULL DEFAULT 10,
                turns_used INTEGER NOT NULL DEFAULT 0,
                max_tokens INTEGER NOT NULL DEFAULT 0,
                tokens_used INTEGER NOT NULL DEFAULT 0,
                max_minutes INTEGER NOT NULL DEFAULT 0,
                keep_improving INTEGER NOT NULL DEFAULT 0,
                status TEXT NOT NULL DEFAULT 'running',
                wait_until_ms INTEGER,
                wait_attempt INTEGER NOT NULL DEFAULT 0,
                last_check_output TEXT NOT NULL DEFAULT '',
                started_at INTEGER NOT NULL,
                updated_at INTEGER NOT NULL,
                FOREIGN KEY (session_id) REFERENCES sessions(id) ON DELETE CASCADE
            );
            CREATE INDEX IF NOT EXISTS idx_goals_session_time
                ON goals(session_id, updated_at DESC);

            CREATE TABLE IF NOT EXISTS automations (
                id TEXT PRIMARY KEY,
                name TEXT NOT NULL,
                prompt TEXT NOT NULL,
                cwd TEXT NOT NULL DEFAULT '',
                session_id TEXT NOT NULL DEFAULT '',
                schedule_kind TEXT NOT NULL DEFAULT 'daily',
                schedule_value TEXT NOT NULL DEFAULT '09:00',
                quiet_start_hour INTEGER,
                quiet_end_hour INTEGER,
                enabled INTEGER NOT NULL DEFAULT 1,
                run_count INTEGER NOT NULL DEFAULT 0,
                last_run_at INTEGER,
                next_run_at INTEGER NOT NULL,
                last_status TEXT NOT NULL DEFAULT 'scheduled',
                last_output TEXT NOT NULL DEFAULT '',
                created_at INTEGER NOT NULL
            );
            "#,
        )
        .map_err(|e| format!("Engine DB migration failed: {e}"))?;

        // Idempotent column migrations for existing Phase 1 databases
        let _ = conn.execute(
            "ALTER TABLE sessions ADD COLUMN plan_model_ref TEXT NOT NULL DEFAULT ''",
            [],
        );
        let _ = conn.execute(
            "ALTER TABLE sessions ADD COLUMN subagent_model_ref TEXT NOT NULL DEFAULT ''",
            [],
        );
        Ok(())
    }

    // -----------------------------------------------------------------------
    // Sessions
    // -----------------------------------------------------------------------

    pub fn create_session(&self, rec: &NativeSessionRecord) -> Result<(), String> {
        let conn = self.conn.lock().map_err(|_| "DB lock poisoned".to_string())?;
        conn.execute(
            r#"
            INSERT INTO sessions (
                id, title, cwd, model_ref, plan_model_ref, subagent_model_ref,
                mode, thought_level, permission_mode,
                summary, pinned_instructions, auto_compact_tokens,
                context_used, context_size, total_input_tokens, total_output_tokens, total_cache_read,
                created_at, updated_at
            ) VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9, ?10, ?11, ?12, ?13, ?14, ?15, ?16, ?17, ?18, ?19)
            "#,
            params![
                rec.id,
                rec.title,
                rec.cwd,
                rec.model_ref,
                rec.plan_model_ref,
                rec.subagent_model_ref,
                rec.mode,
                rec.thought_level,
                rec.permission_mode,
                rec.summary,
                rec.pinned_instructions,
                rec.auto_compact_tokens.map(|v| v as i64),
                rec.context_used as i64,
                rec.context_size as i64,
                rec.total_input_tokens as i64,
                rec.total_output_tokens as i64,
                rec.total_cache_read as i64,
                rec.created_at,
                rec.updated_at,
            ],
        )
        .map_err(|e| format!("Failed creating session: {e}"))?;
        Ok(())
    }

    pub fn get_session(&self, id: &str) -> Result<Option<NativeSessionRecord>, String> {
        let conn = self.conn.lock().map_err(|_| "DB lock poisoned".to_string())?;
        conn.query_row(
            r#"
            SELECT id, title, cwd, model_ref, plan_model_ref, subagent_model_ref,
                   mode, thought_level, permission_mode,
                   summary, pinned_instructions, auto_compact_tokens,
                   context_used, context_size, total_input_tokens, total_output_tokens, total_cache_read,
                   created_at, updated_at
            FROM sessions WHERE id = ?1
            "#,
            params![id],
            Self::row_to_session,
        )
        .optional()
        .map_err(|e| format!("Failed loading session: {e}"))
    }

    pub fn list_sessions(&self, limit: usize) -> Result<Vec<NativeSessionRecord>, String> {
        let conn = self.conn.lock().map_err(|_| "DB lock poisoned".to_string())?;
        let mut stmt = conn
            .prepare(
                r#"
                SELECT id, title, cwd, model_ref, plan_model_ref, subagent_model_ref,
                       mode, thought_level, permission_mode,
                       summary, pinned_instructions, auto_compact_tokens,
                       context_used, context_size, total_input_tokens, total_output_tokens, total_cache_read,
                       created_at, updated_at
                FROM sessions
                ORDER BY updated_at DESC
                LIMIT ?1
                "#,
            )
            .map_err(|e| format!("Failed preparing session list: {e}"))?;
        let rows = stmt
            .query_map(params![limit as i64], Self::row_to_session)
            .map_err(|e| format!("Failed listing sessions: {e}"))?;
        let mut out = Vec::new();
        for row in rows {
            if let Ok(item) = row {
                out.push(item);
            }
        }
        Ok(out)
    }

    /// Saves what a turn produces. The runner holds a copy taken when the turn
    /// started, so it must not write back settings the user may have changed.
    pub fn update_session_progress(&self, rec: &NativeSessionRecord) -> Result<(), String> {
        let conn = self.conn.lock().map_err(|_| "DB lock poisoned".to_string())?;
        conn.execute(
            "UPDATE sessions SET
                title = CASE WHEN title = '' THEN ?2 ELSE title END,
                summary = ?3, context_used = ?4, context_size = ?5,
                total_input_tokens = ?6, total_output_tokens = ?7, total_cache_read = ?8,
                updated_at = ?9
             WHERE id = ?1",
            params![
                rec.id,
                rec.title,
                rec.summary,
                rec.context_used as i64,
                rec.context_size as i64,
                rec.total_input_tokens as i64,
                rec.total_output_tokens as i64,
                rec.total_cache_read as i64,
                rec.updated_at,
            ],
        )
        .map_err(|e| format!("Failed saving session progress: {e}"))?;
        Ok(())
    }

    pub fn update_session(&self, rec: &NativeSessionRecord) -> Result<(), String> {
        let conn = self.conn.lock().map_err(|_| "DB lock poisoned".to_string())?;
        conn.execute(
            r#"
            UPDATE sessions SET
                title = ?2, cwd = ?3, model_ref = ?4, plan_model_ref = ?5,
                subagent_model_ref = ?6, mode = ?7,
                thought_level = ?8, permission_mode = ?9, summary = ?10,
                pinned_instructions = ?11, auto_compact_tokens = ?12,
                context_used = ?13, context_size = ?14,
                total_input_tokens = ?15, total_output_tokens = ?16, total_cache_read = ?17,
                updated_at = ?18
            WHERE id = ?1
            "#,
            params![
                rec.id,
                rec.title,
                rec.cwd,
                rec.model_ref,
                rec.plan_model_ref,
                rec.subagent_model_ref,
                rec.mode,
                rec.thought_level,
                rec.permission_mode,
                rec.summary,
                rec.pinned_instructions,
                rec.auto_compact_tokens.map(|v| v as i64),
                rec.context_used as i64,
                rec.context_size as i64,
                rec.total_input_tokens as i64,
                rec.total_output_tokens as i64,
                rec.total_cache_read as i64,
                rec.updated_at,
            ],
        )
        .map_err(|e| format!("Failed updating session: {e}"))?;
        Ok(())
    }

    pub fn rename_session(&self, id: &str, title: &str) -> Result<bool, String> {
        let conn = self.conn.lock().map_err(|_| "DB lock poisoned".to_string())?;
        let changed = conn
            .execute(
                "UPDATE sessions SET title = ?2 WHERE id = ?1",
                params![id, title],
            )
            .map_err(|e| format!("Failed renaming session: {e}"))?;
        Ok(changed > 0)
    }

    pub fn delete_session(&self, id: &str) -> Result<bool, String> {
        let conn = self.conn.lock().map_err(|_| "DB lock poisoned".to_string())?;
        let changed = conn
            .execute("DELETE FROM sessions WHERE id = ?1", params![id])
            .map_err(|e| format!("Failed deleting session: {e}"))?;
        Ok(changed > 0)
    }

    pub fn fork_session(&self, src_id: &str, new_id: &str, now_ms: i64) -> Result<NativeSessionRecord, String> {
        let mut src = self
            .get_session(src_id)?
            .ok_or_else(|| "Source session not found".to_string())?;
        let msgs = self.load_messages(src_id)?;
        let mut transcripts = self.load_transcripts(src_id)?;
        let mark = self.load_compaction_mark(src_id)?;
        src.id = new_id.to_string();
        src.title = if src.title.trim().is_empty() {
            "Forked chat".to_string()
        } else {
            format!("{} (fork)", src.title.trim())
        };
        src.created_at = now_ms;
        src.updated_at = now_ms;
        self.create_session(&src)?;
        for (idx, mut m) in msgs.into_iter().enumerate() {
            let turn = transcripts.remove(&m.id);
            let marked = mark.as_deref() == Some(m.id.as_str());
            m.id = format!("{}-{}", if m.role == "USER" { "u" } else { "a" }, uuid::Uuid::new_v4());
            m.streaming = false;
            self.upsert_message(new_id, idx as i64, &m)?;
            if let Some(turn) = turn {
                self.save_transcript(new_id, &m.id, &turn)?;
            }
            if marked {
                self.save_compaction_mark(new_id, &m.id)?;
            }
        }
        Ok(src)
    }

    fn row_to_session(row: &rusqlite::Row<'_>) -> rusqlite::Result<NativeSessionRecord> {
        Ok(NativeSessionRecord {
            id: row.get(0)?,
            title: row.get(1)?,
            cwd: row.get(2)?,
            model_ref: row.get(3)?,
            plan_model_ref: row.get(4)?,
            subagent_model_ref: row.get(5)?,
            mode: row.get(6)?,
            thought_level: row.get(7)?,
            permission_mode: row.get(8)?,
            summary: row.get(9)?,
            pinned_instructions: row.get(10)?,
            auto_compact_tokens: row.get::<_, Option<i64>>(11)?.map(|v| v.max(0) as u64),
            context_used: row.get::<_, i64>(12)?.max(0) as u64,
            context_size: row.get::<_, i64>(13)?.max(0) as u64,
            total_input_tokens: row.get::<_, i64>(14)?.max(0) as u64,
            total_output_tokens: row.get::<_, i64>(15)?.max(0) as u64,
            total_cache_read: row.get::<_, i64>(16)?.max(0) as u64,
            created_at: row.get(17)?,
            updated_at: row.get(18)?,
        })
    }

    // -----------------------------------------------------------------------
    // Messages
    // -----------------------------------------------------------------------

    pub fn load_messages(&self, session_id: &str) -> Result<Vec<ChatMessage>, String> {
        let conn = self.conn.lock().map_err(|_| "DB lock poisoned".to_string())?;
        let mut stmt = conn
            .prepare(
                r#"
                SELECT id, role, text, thought, attachments_json, tools_json, plan_json, error, timestamp
                FROM messages
                WHERE session_id = ?1
                ORDER BY seq ASC, timestamp ASC
                "#,
            )
            .map_err(|e| format!("Failed preparing messages query: {e}"))?;
        let rows = stmt
            .query_map(params![session_id], |row| {
                let att_raw: String = row.get(4)?;
                let tools_raw: String = row.get(5)?;
                let plan_raw: String = row.get(6)?;
                let attachments: Vec<AttachmentRef> =
                    serde_json::from_str(&att_raw).unwrap_or_default();
                let tools: Vec<ToolCallState> =
                    serde_json::from_str(&tools_raw).unwrap_or_default();
                let plan: Vec<PlanEntry> = serde_json::from_str(&plan_raw).unwrap_or_default();
                Ok(ChatMessage {
                    id: row.get(0)?,
                    role: row.get(1)?,
                    text: row.get(2)?,
                    thought: row.get(3)?,
                    attachments,
                    tools,
                    plan,
                    streaming: false,
                    error: row.get(7)?,
                    timestamp: row.get(8)?,
                })
            })
            .map_err(|e| format!("Failed querying messages: {e}"))?;
        let mut out = Vec::new();
        for r in rows {
            if let Ok(m) = r {
                out.push(m);
            }
        }
        Ok(out)
    }

    pub fn upsert_message(&self, session_id: &str, seq: i64, msg: &ChatMessage) -> Result<(), String> {
        let conn = self.conn.lock().map_err(|_| "DB lock poisoned".to_string())?;
        let att_json = serde_json::to_string(&msg.attachments).unwrap_or_else(|_| "[]".to_string());
        let tools_json = serde_json::to_string(&msg.tools).unwrap_or_else(|_| "[]".to_string());
        let plan_json = serde_json::to_string(&msg.plan).unwrap_or_else(|_| "[]".to_string());
        conn.execute(
            r#"
            INSERT INTO messages (
                id, session_id, seq, role, text, thought,
                attachments_json, tools_json, plan_json, error, timestamp
            ) VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9, ?10, ?11)
            ON CONFLICT(id) DO UPDATE SET
                text = excluded.text,
                thought = excluded.thought,
                attachments_json = excluded.attachments_json,
                tools_json = excluded.tools_json,
                plan_json = excluded.plan_json,
                error = excluded.error
            "#,
            params![
                msg.id,
                session_id,
                seq,
                msg.role,
                msg.text,
                msg.thought,
                att_json,
                tools_json,
                plan_json,
                msg.error,
                msg.timestamp,
            ],
        )
        .map_err(|e| format!("Failed upserting message: {e}"))?;
        Ok(())
    }

    pub fn clear_messages(&self, session_id: &str) -> Result<(), String> {
        let conn = self.conn.lock().map_err(|_| "DB lock poisoned".to_string())?;
        conn.execute("DELETE FROM messages WHERE session_id = ?1", params![session_id])
            .map_err(|e| format!("Failed clearing messages: {e}"))?;
        conn.execute("DELETE FROM transcripts WHERE session_id = ?1", params![session_id])
            .map_err(|e| format!("Failed clearing transcripts: {e}"))?;
        conn.execute("DELETE FROM compaction_marks WHERE session_id = ?1", params![session_id])
            .map_err(|e| format!("Failed clearing compaction mark: {e}"))?;
        Ok(())
    }

    // -----------------------------------------------------------------------
    // LLM Transcripts (tool calls + results per assistant turn)
    // -----------------------------------------------------------------------

    pub fn save_transcript(&self, session_id: &str, message_id: &str, turn: &[LlmMessage]) -> Result<(), String> {
        let data = serde_json::to_string(turn).map_err(|e| format!("Failed encoding transcript: {e}"))?;
        let conn = self.conn.lock().map_err(|_| "DB lock poisoned".to_string())?;
        conn.execute(
            "INSERT INTO transcripts (message_id, session_id, data_json) VALUES (?1, ?2, ?3)
             ON CONFLICT(message_id) DO UPDATE SET data_json = excluded.data_json",
            params![message_id, session_id, data],
        )
        .map_err(|e| format!("Failed saving transcript: {e}"))?;
        Ok(())
    }

    pub fn load_transcripts(&self, session_id: &str) -> Result<HashMap<String, Vec<LlmMessage>>, String> {
        let conn = self.conn.lock().map_err(|_| "DB lock poisoned".to_string())?;
        let mut stmt = conn
            .prepare("SELECT message_id, data_json FROM transcripts WHERE session_id = ?1")
            .map_err(|e| format!("Failed preparing transcripts query: {e}"))?;
        let rows = stmt
            .query_map(params![session_id], |row| {
                Ok((row.get::<_, String>(0)?, row.get::<_, String>(1)?))
            })
            .map_err(|e| format!("Failed querying transcripts: {e}"))?;
        Ok(rows
            .filter_map(Result::ok)
            .filter_map(|(id, raw)| serde_json::from_str(&raw).ok().map(|turn| (id, turn)))
            .collect())
    }

    pub fn save_compaction_mark(&self, session_id: &str, message_id: &str) -> Result<(), String> {
        let conn = self.conn.lock().map_err(|_| "DB lock poisoned".to_string())?;
        conn.execute(
            "INSERT INTO compaction_marks (session_id, message_id) VALUES (?1, ?2)
             ON CONFLICT(session_id) DO UPDATE SET message_id = excluded.message_id",
            params![session_id, message_id],
        )
        .map_err(|e| format!("Failed saving compaction mark: {e}"))?;
        Ok(())
    }

    pub fn load_compaction_mark(&self, session_id: &str) -> Result<Option<String>, String> {
        let conn = self.conn.lock().map_err(|_| "DB lock poisoned".to_string())?;
        conn.query_row(
            "SELECT message_id FROM compaction_marks WHERE session_id = ?1",
            params![session_id],
            |row| row.get(0),
        )
        .optional()
        .map_err(|e| format!("Failed loading compaction mark: {e}"))
    }

    // -----------------------------------------------------------------------
    // Durable File Checkpoints (gzip blobs + SHA-256)
    // -----------------------------------------------------------------------

    pub fn record_checkpoint(
        &self,
        session_id: &str,
        message_id: &str,
        tool_call_id: &str,
        file_path: &str,
        before: Option<&[u8]>,
        after: Option<&[u8]>,
        added_lines: u32,
        deleted_lines: u32,
    ) -> Result<FileCheckpointMeta, String> {
        const MAX_CHECKPOINT_BYTES: usize = 16 * 1024 * 1024;
        if before.is_some_and(|b| b.len() > MAX_CHECKPOINT_BYTES)
            || after.is_some_and(|b| b.len() > MAX_CHECKPOINT_BYTES)
        {
            return Err("File exceeds 16 MB checkpoint limit".to_string());
        }
        let id = format!("cp-{}", &uuid::Uuid::new_v4().to_string()[..12]);
        let existed_before = before.is_some();
        let before_sha = before.map(sha256_hex);
        let after_sha = after.map(sha256_hex);
        let before_gz = before.map(gzip_compress).transpose()?;
        let after_gz = after.map(gzip_compress).transpose()?;
        let now = chrono::Utc::now().timestamp_millis();

        let conn = self.conn.lock().map_err(|_| "DB lock poisoned".to_string())?;
        conn.execute(
            r#"
            INSERT INTO checkpoints (
                id, session_id, message_id, tool_call_id, file_path,
                existed_before, before_gz, before_sha256, after_gz, after_sha256,
                added_lines, deleted_lines, created_at
            ) VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9, ?10, ?11, ?12, ?13)
            "#,
            params![
                id,
                session_id,
                message_id,
                tool_call_id,
                file_path,
                if existed_before { 1i32 } else { 0i32 },
                before_gz,
                before_sha,
                after_gz,
                after_sha,
                added_lines as i64,
                deleted_lines as i64,
                now,
            ],
        )
        .map_err(|e| format!("Failed recording checkpoint: {e}"))?;

        Ok(FileCheckpointMeta {
            id,
            session_id: session_id.to_string(),
            message_id: message_id.to_string(),
            tool_call_id: tool_call_id.to_string(),
            file_path: file_path.to_string(),
            existed_before,
            before_sha256: before_sha,
            after_sha256: after_sha,
            added_lines,
            deleted_lines,
            created_at: now,
        })
    }

    pub fn list_checkpoints(
        &self,
        session_id: &str,
        file_filter: Option<&str>,
        limit: usize,
    ) -> Result<Vec<FileCheckpointMeta>, String> {
        let conn = self.conn.lock().map_err(|_| "DB lock poisoned".to_string())?;
        let mut out = Vec::new();
        if let Some(fp) = file_filter {
            let mut stmt = conn
                .prepare(
                    r#"
                    SELECT id, session_id, message_id, tool_call_id, file_path,
                           existed_before, before_sha256, after_sha256, added_lines, deleted_lines, created_at
                    FROM checkpoints
                    WHERE session_id = ?1 AND file_path = ?2
                    ORDER BY created_at DESC, rowid DESC
                    LIMIT ?3
                    "#,
                )
                .map_err(|e| format!("Failed preparing checkpoints query: {e}"))?;
            let rows = stmt
                .query_map(params![session_id, fp, limit as i64], Self::row_to_cp_meta)
                .map_err(|e| format!("Failed listing checkpoints: {e}"))?;
            for r in rows.flatten() {
                out.push(r);
            }
        } else {
            let mut stmt = conn
                .prepare(
                    r#"
                    SELECT id, session_id, message_id, tool_call_id, file_path,
                           existed_before, before_sha256, after_sha256, added_lines, deleted_lines, created_at
                    FROM checkpoints
                    WHERE session_id = ?1
                    ORDER BY created_at DESC, rowid DESC
                    LIMIT ?2
                    "#,
                )
                .map_err(|e| format!("Failed preparing checkpoints query: {e}"))?;
            let rows = stmt
                .query_map(params![session_id, limit as i64], Self::row_to_cp_meta)
                .map_err(|e| format!("Failed listing checkpoints: {e}"))?;
            for r in rows.flatten() {
                out.push(r);
            }
        }
        Ok(out)
    }

    pub fn load_checkpoint(&self, checkpoint_id: &str) -> Result<Option<FileCheckpointBlob>, String> {
        let conn = self.conn.lock().map_err(|_| "DB lock poisoned".to_string())?;
        let row_opt = conn
            .query_row(
                r#"
                SELECT id, session_id, message_id, tool_call_id, file_path,
                       existed_before, before_sha256, after_sha256, added_lines, deleted_lines, created_at,
                       before_gz, after_gz
                FROM checkpoints WHERE id = ?1
                "#,
                params![checkpoint_id],
                |row| {
                    let meta = Self::row_to_cp_meta(row)?;
                    let before_gz: Option<Vec<u8>> = row.get(11)?;
                    let after_gz: Option<Vec<u8>> = row.get(12)?;
                    Ok((meta, before_gz, after_gz))
                },
            )
            .optional()
            .map_err(|e| format!("Failed loading checkpoint: {e}"))?;

        let Some((meta, before_gz, after_gz)) = row_opt else {
            return Ok(None);
        };
        let before_bytes = before_gz.as_deref().map(gzip_decompress).transpose()?;
        let after_bytes = after_gz.as_deref().map(gzip_decompress).transpose()?;
        Ok(Some(FileCheckpointBlob {
            meta,
            before_bytes,
            after_bytes,
        }))
    }

    fn row_to_cp_meta(row: &rusqlite::Row<'_>) -> rusqlite::Result<FileCheckpointMeta> {
        Ok(FileCheckpointMeta {
            id: row.get(0)?,
            session_id: row.get(1)?,
            message_id: row.get(2)?,
            tool_call_id: row.get(3)?,
            file_path: row.get(4)?,
            existed_before: row.get::<_, i32>(5)? != 0,
            before_sha256: row.get(6)?,
            after_sha256: row.get(7)?,
            added_lines: row.get::<_, i64>(8)?.max(0) as u32,
            deleted_lines: row.get::<_, i64>(9)?.max(0) as u32,
            created_at: row.get(10)?,
        })
    }

    // -----------------------------------------------------------------------
    // Structured Universal Memory
    // -----------------------------------------------------------------------

    pub fn upsert_memory(&self, mem: &StructuredMemory) -> Result<(), String> {
        let conn = self.conn.lock().map_err(|_| "DB lock poisoned".to_string())?;
        let triggers_json = serde_json::to_string(&mem.triggers).unwrap_or_else(|_| "[]".to_string());
        conn.execute(
            r#"
            INSERT INTO memories (
                id, folder, scope, project_cwd, content, triggers_json,
                only_when_triggered, pinned, created_at, updated_at
            ) VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9, ?10)
            ON CONFLICT(id) DO UPDATE SET
                folder = excluded.folder,
                scope = excluded.scope,
                project_cwd = excluded.project_cwd,
                content = excluded.content,
                triggers_json = excluded.triggers_json,
                only_when_triggered = excluded.only_when_triggered,
                pinned = excluded.pinned,
                updated_at = excluded.updated_at
            "#,
            params![
                mem.id,
                mem.folder,
                mem.scope,
                mem.project_cwd,
                mem.content,
                triggers_json,
                if mem.only_when_triggered { 1i32 } else { 0i32 },
                if mem.pinned { 1i32 } else { 0i32 },
                mem.created_at,
                mem.updated_at,
            ],
        )
        .map_err(|e| format!("Failed saving memory: {e}"))?;
        Ok(())
    }

    pub fn delete_memory(&self, id: &str) -> Result<bool, String> {
        let conn = self.conn.lock().map_err(|_| "DB lock poisoned".to_string())?;
        let n = conn
            .execute("DELETE FROM memories WHERE id = ?1", params![id])
            .map_err(|e| format!("Failed deleting memory: {e}"))?;
        Ok(n > 0)
    }

    pub fn list_memories(&self, project_cwd: Option<&str>) -> Result<Vec<StructuredMemory>, String> {
        let conn = self.conn.lock().map_err(|_| "DB lock poisoned".to_string())?;
        let mut stmt = conn
            .prepare(
                r#"
                SELECT id, folder, scope, project_cwd, content, triggers_json,
                       only_when_triggered, pinned, created_at, updated_at
                FROM memories
                WHERE scope = 'global' OR (?1 != '' AND project_cwd = ?1)
                ORDER BY pinned DESC, updated_at DESC
                "#,
            )
            .map_err(|e| format!("Failed preparing memory query: {e}"))?;
        let cwd = project_cwd.unwrap_or("");
        let rows = stmt
            .query_map(params![cwd], |row| {
                let trig_raw: String = row.get(5)?;
                let triggers: Vec<String> = serde_json::from_str(&trig_raw).unwrap_or_default();
                Ok(StructuredMemory {
                    id: row.get(0)?,
                    folder: row.get(1)?,
                    scope: row.get(2)?,
                    project_cwd: row.get(3)?,
                    content: row.get(4)?,
                    triggers,
                    only_when_triggered: row.get::<_, i32>(6)? != 0,
                    pinned: row.get::<_, i32>(7)? != 0,
                    created_at: row.get(8)?,
                    updated_at: row.get(9)?,
                })
            })
            .map_err(|e| format!("Failed querying memories: {e}"))?;
        Ok(rows.flatten().collect())
    }

    // -----------------------------------------------------------------------
    // Persistent Prompt Queue
    // -----------------------------------------------------------------------

    pub fn enqueue_prompt(&self, item: &QueuedPromptItem) -> Result<(), String> {
        let conn = self.conn.lock().map_err(|_| "DB lock poisoned".to_string())?;
        let att_json = serde_json::to_string(&item.attachments).unwrap_or_else(|_| "[]".to_string());
        conn.execute(
            r#"
            INSERT INTO queued_prompts (id, session_id, text, attachments_json, steer_mode, created_at)
            VALUES (?1, ?2, ?3, ?4, ?5, ?6)
            "#,
            params![
                item.id,
                item.session_id,
                item.text,
                att_json,
                item.steer_mode,
                item.created_at,
            ],
        )
        .map_err(|e| format!("Failed enqueueing prompt: {e}"))?;
        Ok(())
    }

    pub fn pop_queued_prompt(&self, session_id: &str) -> Result<Option<QueuedPromptItem>, String> {
        let conn = self.conn.lock().map_err(|_| "DB lock poisoned".to_string())?;
        let item = conn
            .query_row(
                r#"
                SELECT id, session_id, text, attachments_json, steer_mode, created_at
                FROM queued_prompts
                WHERE session_id = ?1
                ORDER BY created_at ASC
                LIMIT 1
                "#,
                params![session_id],
                |row| {
                    let att_raw: String = row.get(3)?;
                    Ok(QueuedPromptItem {
                        id: row.get(0)?,
                        session_id: row.get(1)?,
                        text: row.get(2)?,
                        attachments: serde_json::from_str(&att_raw).unwrap_or_default(),
                        steer_mode: row.get(4)?,
                        created_at: row.get(5)?,
                    })
                },
            )
            .optional()
            .map_err(|e| format!("Failed reading queue: {e}"))?;
        if let Some(ref it) = item {
            let _ = conn.execute("DELETE FROM queued_prompts WHERE id = ?1", params![it.id]);
        }
        Ok(item)
    }

    pub fn list_queued_prompts(&self, session_id: &str) -> Result<Vec<QueuedPromptItem>, String> {
        let conn = self.conn.lock().map_err(|_| "DB lock poisoned".to_string())?;
        let mut stmt = conn
            .prepare(
                r#"
                SELECT id, session_id, text, attachments_json, steer_mode, created_at
                FROM queued_prompts
                WHERE session_id = ?1
                ORDER BY created_at ASC
                "#,
            )
            .map_err(|e| format!("Failed preparing queue list: {e}"))?;
        let rows = stmt
            .query_map(params![session_id], |row| {
                let att_raw: String = row.get(3)?;
                Ok(QueuedPromptItem {
                    id: row.get(0)?,
                    session_id: row.get(1)?,
                    text: row.get(2)?,
                    attachments: serde_json::from_str(&att_raw).unwrap_or_default(),
                    steer_mode: row.get(4)?,
                    created_at: row.get(5)?,
                })
            })
            .map_err(|e| format!("Failed listing queue: {e}"))?;
        Ok(rows.flatten().collect())
    }

    pub fn remove_queued_prompt(&self, id: &str) -> Result<bool, String> {
        let conn = self.conn.lock().map_err(|_| "DB lock poisoned".to_string())?;
        let n = conn
            .execute("DELETE FROM queued_prompts WHERE id = ?1", params![id])
            .map_err(|e| format!("Failed deleting queued prompt: {e}"))?;
        Ok(n > 0)
    }

    // -----------------------------------------------------------------------
    // Usage Telemetry
    // -----------------------------------------------------------------------

    pub fn record_usage(&self, entry: &UsageEntry) -> Result<(), String> {
        let conn = self.conn.lock().map_err(|_| "DB lock poisoned".to_string())?;
        conn.execute(
            r#"
            INSERT INTO usage_log (
                session_id, provider_id, model_id,
                input_tokens, output_tokens, cache_read_tokens,
                duration_ms, first_token_ms, status, created_at
            ) VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9, ?10)
            "#,
            params![
                entry.session_id,
                entry.provider_id,
                entry.model_id,
                entry.input_tokens as i64,
                entry.output_tokens as i64,
                entry.cache_read_tokens as i64,
                entry.duration_ms as i64,
                entry.first_token_ms as i64,
                entry.status,
                entry.created_at,
            ],
        )
        .map_err(|e| format!("Failed recording usage: {e}"))?;
        Ok(())
    }

    pub fn get_usage_summary(&self, session_id: Option<&str>) -> Result<UsageSummary, String> {
        let conn = self.conn.lock().map_err(|_| "DB lock poisoned".to_string())?;
        let (sql, bind_sid) = if let Some(sid) = session_id {
            (
                "SELECT COUNT(*), COALESCE(SUM(input_tokens), 0), COALESCE(SUM(output_tokens), 0), COALESCE(SUM(cache_read_tokens), 0), COALESCE(SUM(duration_ms), 0), COALESCE(AVG(first_token_ms), 0) FROM usage_log WHERE session_id = ?1",
                Some(sid),
            )
        } else {
            (
                "SELECT COUNT(*), COALESCE(SUM(input_tokens), 0), COALESCE(SUM(output_tokens), 0), COALESCE(SUM(cache_read_tokens), 0), COALESCE(SUM(duration_ms), 0), COALESCE(AVG(first_token_ms), 0) FROM usage_log",
                None,
            )
        };
        let row_fn = |row: &rusqlite::Row<'_>| -> rusqlite::Result<UsageSummary> {
            let turns = row.get::<_, i64>(0)?.max(0) as u64;
            let input_tokens = row.get::<_, i64>(1)?.max(0) as u64;
            let output_tokens = row.get::<_, i64>(2)?.max(0) as u64;
            let cache_read_tokens = row.get::<_, i64>(3)?.max(0) as u64;
            let total_duration_ms = row.get::<_, i64>(4)?.max(0) as u64;
            let avg_first_token_ms = row.get::<_, f64>(5)?.max(0.0) as u64;
            let avg_tokens_per_sec = if total_duration_ms > 0 {
                (output_tokens as f64) / (total_duration_ms as f64 / 1000.0)
            } else {
                0.0
            };
            Ok(UsageSummary {
                turns,
                input_tokens,
                output_tokens,
                cache_read_tokens,
                total_duration_ms,
                avg_first_token_ms,
                avg_tokens_per_sec,
            })
        };
        if let Some(sid) = bind_sid {
            conn.query_row(sql, params![sid], row_fn)
                .map_err(|e| format!("Failed reading session usage: {e}"))
        } else {
            conn.query_row(sql, [], row_fn)
                .map_err(|e| format!("Failed reading global usage: {e}"))
        }
    }

    // -----------------------------------------------------------------------
    // Autonomous Goals
    // -----------------------------------------------------------------------

    pub fn upsert_goal(&self, g: &GoalRecord) -> Result<(), String> {
        let conn = self.conn.lock().map_err(|_| "DB lock poisoned".to_string())?;
        conn.execute(
            r#"
            INSERT INTO goals (
                id, session_id, objective, verify_command,
                max_turns, turns_used, max_tokens, tokens_used, max_minutes,
                keep_improving, status, wait_until_ms, wait_attempt,
                last_check_output, started_at, updated_at
            ) VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9, ?10, ?11, ?12, ?13, ?14, ?15, ?16)
            ON CONFLICT(id) DO UPDATE SET
                turns_used = excluded.turns_used,
                tokens_used = excluded.tokens_used,
                status = excluded.status,
                wait_until_ms = excluded.wait_until_ms,
                wait_attempt = excluded.wait_attempt,
                last_check_output = excluded.last_check_output,
                updated_at = excluded.updated_at
            "#,
            params![
                g.id,
                g.session_id,
                g.objective,
                g.verify_command,
                g.max_turns as i64,
                g.turns_used as i64,
                g.max_tokens as i64,
                g.tokens_used as i64,
                g.max_minutes as i64,
                if g.keep_improving { 1i32 } else { 0i32 },
                g.status,
                g.wait_until_ms,
                g.wait_attempt as i64,
                g.last_check_output,
                g.started_at,
                g.updated_at,
            ],
        )
        .map_err(|e| format!("Failed saving goal: {e}"))?;
        Ok(())
    }

    pub fn latest_goal_for_session(&self, session_id: &str) -> Result<Option<GoalRecord>, String> {
        let conn = self.conn.lock().map_err(|_| "DB lock poisoned".to_string())?;
        conn.query_row(
            r#"
            SELECT id, session_id, objective, verify_command,
                   max_turns, turns_used, max_tokens, tokens_used, max_minutes,
                   keep_improving, status, wait_until_ms, wait_attempt,
                   last_check_output, started_at, updated_at
            FROM goals
            WHERE session_id = ?1
            ORDER BY updated_at DESC
            LIMIT 1
            "#,
            params![session_id],
            Self::row_to_goal,
        )
        .optional()
        .map_err(|e| format!("Failed loading latest goal: {e}"))
    }

    fn row_to_goal(row: &rusqlite::Row<'_>) -> rusqlite::Result<GoalRecord> {
        Ok(GoalRecord {
            id: row.get(0)?,
            session_id: row.get(1)?,
            objective: row.get(2)?,
            verify_command: row.get(3)?,
            max_turns: row.get::<_, i64>(4)?.max(1) as u32,
            turns_used: row.get::<_, i64>(5)?.max(0) as u32,
            max_tokens: row.get::<_, i64>(6)?.max(0) as u64,
            tokens_used: row.get::<_, i64>(7)?.max(0) as u64,
            max_minutes: row.get::<_, i64>(8)?.max(0) as u32,
            keep_improving: row.get::<_, i32>(9)? != 0,
            status: row.get(10)?,
            wait_until_ms: row.get(11)?,
            wait_attempt: row.get::<_, i64>(12)?.max(0) as u32,
            last_check_output: row.get(13)?,
            started_at: row.get(14)?,
            updated_at: row.get(15)?,
        })
    }

    pub fn list_recent_usage(&self, limit: usize) -> Result<Vec<UsageEntry>, String> {
        let conn = self.conn.lock().map_err(|_| "DB lock poisoned".to_string())?;
        let mut stmt = conn
            .prepare(
                r#"
                SELECT session_id, provider_id, model_id, input_tokens, output_tokens,
                       cache_read_tokens, duration_ms, first_token_ms, status, created_at
                FROM usage_log
                ORDER BY created_at DESC
                LIMIT ?1
                "#,
            )
            .map_err(|e| format!("Failed preparing recent usage query: {e}"))?;
        let rows = stmt
            .query_map(params![limit as i64], |row| {
                Ok(UsageEntry {
                    session_id: row.get(0)?,
                    provider_id: row.get(1)?,
                    model_id: row.get(2)?,
                    input_tokens: row.get::<_, i64>(3)?.max(0) as u64,
                    output_tokens: row.get::<_, i64>(4)?.max(0) as u64,
                    cache_read_tokens: row.get::<_, i64>(5)?.max(0) as u64,
                    duration_ms: row.get::<_, i64>(6)?.max(0) as u64,
                    first_token_ms: row.get::<_, i64>(7)?.max(0) as u64,
                    status: row.get(8)?,
                    created_at: row.get(9)?,
                })
            })
            .map_err(|e| format!("Failed querying recent usage: {e}"))?;
        Ok(rows.flatten().collect())
    }

    // -----------------------------------------------------------------------
    // Scheduled Automations
    // -----------------------------------------------------------------------

    pub fn upsert_automation(&self, a: &AutomationRecord) -> Result<(), String> {
        let conn = self.conn.lock().map_err(|_| "DB lock poisoned".to_string())?;
        conn.execute(
            r#"
            INSERT INTO automations (
                id, name, prompt, cwd, session_id, schedule_kind, schedule_value,
                quiet_start_hour, quiet_end_hour, enabled, run_count,
                last_run_at, next_run_at, last_status, last_output, created_at
            ) VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9, ?10, ?11, ?12, ?13, ?14, ?15, ?16)
            ON CONFLICT(id) DO UPDATE SET
                name = excluded.name,
                prompt = excluded.prompt,
                cwd = excluded.cwd,
                session_id = excluded.session_id,
                schedule_kind = excluded.schedule_kind,
                schedule_value = excluded.schedule_value,
                quiet_start_hour = excluded.quiet_start_hour,
                quiet_end_hour = excluded.quiet_end_hour,
                enabled = excluded.enabled,
                run_count = excluded.run_count,
                last_run_at = excluded.last_run_at,
                next_run_at = excluded.next_run_at,
                last_status = excluded.last_status,
                last_output = excluded.last_output
            "#,
            params![
                a.id,
                a.name,
                a.prompt,
                a.cwd,
                a.session_id,
                a.schedule_kind,
                a.schedule_value,
                a.quiet_start_hour.map(|v| v as i64),
                a.quiet_end_hour.map(|v| v as i64),
                if a.enabled { 1i32 } else { 0i32 },
                a.run_count as i64,
                a.last_run_at,
                a.next_run_at,
                a.last_status,
                a.last_output,
                a.created_at,
            ],
        )
        .map_err(|e| format!("Failed saving automation: {e}"))?;
        Ok(())
    }

    pub fn list_automations(&self) -> Result<Vec<AutomationRecord>, String> {
        let conn = self.conn.lock().map_err(|_| "DB lock poisoned".to_string())?;
        let mut stmt = conn
            .prepare(
                r#"
                SELECT id, name, prompt, cwd, session_id, schedule_kind, schedule_value,
                       quiet_start_hour, quiet_end_hour, enabled, run_count,
                       last_run_at, next_run_at, last_status, last_output, created_at
                FROM automations
                ORDER BY created_at DESC
                "#,
            )
            .map_err(|e| format!("Failed preparing automations list: {e}"))?;
        let rows = stmt
            .query_map([], |row| {
                Ok(AutomationRecord {
                    id: row.get(0)?,
                    name: row.get(1)?,
                    prompt: row.get(2)?,
                    cwd: row.get(3)?,
                    session_id: row.get(4)?,
                    schedule_kind: row.get(5)?,
                    schedule_value: row.get(6)?,
                    quiet_start_hour: row.get::<_, Option<i64>>(7)?.map(|v| v.max(0) as u32),
                    quiet_end_hour: row.get::<_, Option<i64>>(8)?.map(|v| v.max(0) as u32),
                    enabled: row.get::<_, i32>(9)? != 0,
                    run_count: row.get::<_, i64>(10)?.max(0) as u32,
                    last_run_at: row.get(11)?,
                    next_run_at: row.get(12)?,
                    last_status: row.get(13)?,
                    last_output: row.get(14)?,
                    created_at: row.get(15)?,
                })
            })
            .map_err(|e| format!("Failed listing automations: {e}"))?;
        Ok(rows.flatten().collect())
    }

    pub fn set_automation_enabled(&self, id: &str, enabled: bool) -> Result<bool, String> {
        let conn = self.conn.lock().map_err(|_| "DB lock poisoned".to_string())?;
        let n = conn
            .execute(
                "UPDATE automations SET enabled = ?2 WHERE id = ?1",
                params![id, if enabled { 1i32 } else { 0i32 }],
            )
            .map_err(|e| format!("Failed toggling automation: {e}"))?;
        Ok(n > 0)
    }

    pub fn delete_automation(&self, id: &str) -> Result<bool, String> {
        let conn = self.conn.lock().map_err(|_| "DB lock poisoned".to_string())?;
        let n = conn
            .execute("DELETE FROM automations WHERE id = ?1", params![id])
            .map_err(|e| format!("Failed deleting automation: {e}"))?;
        Ok(n > 0)
    }
}

pub fn sha256_hex(data: &[u8]) -> String {
    let mut hasher = Sha256::new();
    hasher.update(data);
    hasher
        .finalize()
        .iter()
        .map(|b| format!("{b:02x}"))
        .collect()
}

fn gzip_compress(data: &[u8]) -> Result<Vec<u8>, String> {
    let mut enc = GzEncoder::new(Vec::new(), Compression::fast());
    enc.write_all(data)
        .map_err(|e| format!("Gzip compress failed: {e}"))?;
    enc.finish()
        .map_err(|e| format!("Gzip finish failed: {e}"))
}

fn gzip_decompress(data: &[u8]) -> Result<Vec<u8>, String> {
    let mut dec = GzDecoder::new(data);
    let mut out = Vec::new();
    dec.read_to_end(&mut out)
        .map_err(|e| format!("Gzip decompress failed: {e}"))?;
    Ok(out)
}

#[cfg(test)]
mod tests {
    use super::*;

    fn temp_db() -> (EngineDb, std::path::PathBuf) {
        let dir = std::env::temp_dir().join(format!("sevensins-db-{}", uuid::Uuid::new_v4()));
        let path = dir.join("engine.db");
        let db = EngineDb::open(&path).expect("open db");
        (db, dir)
    }

    #[test]
    fn session_messages_fork_and_checkpoints_roundtrip() {
        let (db, dir) = temp_db();
        let now = 1_700_000_000_000i64;
        let rec = NativeSessionRecord {
            id: "sess-1".into(),
            title: "Build Engine".into(),
            cwd: "/tmp".into(),
            model_ref: "openai/gpt-5".into(),
            plan_model_ref: "anthropic/claude-opus-4".into(),
            subagent_model_ref: "openai/gpt-5-mini".into(),
            mode: "code".into(),
            thought_level: "high".into(),
            permission_mode: "confirm_risky".into(),
            summary: String::new(),
            pinned_instructions: String::new(),
            auto_compact_tokens: None,
            context_used: 1200,
            context_size: 128_000,
            total_input_tokens: 1000,
            total_output_tokens: 200,
            total_cache_read: 0,
            created_at: now,
            updated_at: now,
        };
        db.create_session(&rec).unwrap();
        assert_eq!(db.list_sessions(10).unwrap().len(), 1);

        let msg = ChatMessage {
            id: "u-1".into(),
            role: "USER".into(),
            text: "hello engine".into(),
            thought: String::new(),
            attachments: Vec::new(),
            tools: Vec::new(),
            plan: Vec::new(),
            streaming: false,
            timestamp: now,
            error: None,
        };
        db.upsert_message("sess-1", 0, &msg).unwrap();
        let loaded = db.load_messages("sess-1").unwrap();
        assert_eq!(loaded.len(), 1);
        assert_eq!(loaded[0].text, "hello engine");

        let cp = db
            .record_checkpoint(
                "sess-1",
                "a-1",
                "tc-1",
                "/tmp/a.txt",
                Some(b"old line\n"),
                Some(b"new line\n"),
                1,
                1,
            )
            .unwrap();
        let blob = db.load_checkpoint(&cp.id).unwrap().unwrap();
        assert_eq!(blob.before_bytes.as_deref(), Some(&b"old line\n"[..]));
        assert_eq!(blob.after_bytes.as_deref(), Some(&b"new line\n"[..]));

        let forked = db.fork_session("sess-1", "sess-2", now + 10).unwrap();
        assert_eq!(forked.title, "Build Engine (fork)");
        assert_eq!(db.load_messages("sess-2").unwrap().len(), 1);

        assert!(db.rename_session("sess-1", "Renamed").unwrap());
        assert_eq!(db.get_session("sess-1").unwrap().unwrap().title, "Renamed");
        assert!(db.delete_session("sess-1").unwrap());
        assert!(db.get_session("sess-1").unwrap().is_none());

        let _ = std::fs::remove_dir_all(dir);
    }
}
