//! Autonomous Cron / Interval Scheduler inside `sevensinsd`.
//!
//! Runs continuously inside the Linux daemon (immune to Android Doze),
//! supports interval, hourly, daily (HH:MM), and one-shot schedules, quiet
//! hours, occurrence-safe execution, and the native `automation` agent tool.

use crate::engine::db::{AutomationRecord, EngineDb};
use crate::engine::NativeEngine;
use chrono::{Local, Timelike};
use serde::{Deserialize, Serialize};
use serde_json::Value;
use std::sync::Arc;
use std::time::Duration;

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct CreateAutomationSpec {
    pub name: String,
    pub prompt: String,
    #[serde(default)]
    pub cwd: String,
    #[serde(default)]
    pub session_id: String,
    /// "interval" | "hourly" | "daily" | "once"
    #[serde(default = "default_sched_kind")]
    pub schedule_kind: String,
    /// Minutes for interval (min 5), or HH:MM (24h) for daily, or epoch ms for once
    #[serde(default)]
    pub schedule_value: String,
    #[serde(default)]
    pub quiet_start_hour: Option<u32>,
    #[serde(default)]
    pub quiet_end_hour: Option<u32>,
    #[serde(default = "default_true")]
    pub enabled: bool,
}

fn default_sched_kind() -> String {
    "daily".to_string()
}

fn default_true() -> bool {
    true
}

pub fn compute_next_run_ms(kind: &str, value: &str, now_ms: i64) -> Result<i64, String> {
    match kind.trim().to_ascii_lowercase().as_str() {
        "interval" => {
            let mins = value
                .trim()
                .parse::<i64>()
                .unwrap_or(60)
                .clamp(5, 24 * 60 * 7);
            Ok(now_ms + mins * 60_000)
        }
        "hourly" => Ok(now_ms + 60 * 60_000),
        "daily" => {
            let (hh, mm) = parse_hhmm(value).unwrap_or((9, 0));
            let now = Local::now();
            let target_today = now
                .date_naive()
                .and_hms_opt(hh, mm, 0)
                .ok_or_else(|| "Invalid daily time".to_string())?;
            let today_dt = target_today
                .and_local_timezone(Local)
                .earliest()
                .ok_or_else(|| "Local timezone resolution failed".to_string())?;
            let candidate = if today_dt.timestamp_millis() > now_ms + 5_000 {
                today_dt
            } else {
                let tomorrow = now.date_naive().succ_opt().unwrap_or(now.date_naive());
                tomorrow
                    .and_hms_opt(hh, mm, 0)
                    .and_then(|dt| dt.and_local_timezone(Local).earliest())
                    .unwrap_or(today_dt + chrono::Duration::days(1))
            };
            Ok(candidate.timestamp_millis())
        }
        "once" => {
            if let Ok(ts) = value.trim().parse::<i64>() {
                return Ok(if ts < 10_000_000_000 { ts * 1000 } else { ts });
            }
            if let Ok(dt) = chrono::DateTime::parse_from_rfc3339(value.trim()) {
                return Ok(dt.timestamp_millis());
            }
            // Fallback: treat as "+Nm" relative minutes
            if let Some(m) = value.trim().strip_prefix('+').and_then(|s| s.strip_suffix('m')) {
                if let Ok(mins) = m.parse::<i64>() {
                    return Ok(now_ms + mins.max(1) * 60_000);
                }
            }
            Err("Invalid 'once' schedule_value (use RFC3339, epoch ms, or '+15m')".to_string())
        }
        other => Err(format!("Unsupported schedule_kind: {other}")),
    }
}

fn parse_hhmm(raw: &str) -> Option<(u32, u32)> {
    let (h, m) = raw.trim().split_once(':')?;
    let hh = h.trim().parse::<u32>().ok()?;
    let mm = m.trim().parse::<u32>().ok()?;
    if hh < 24 && mm < 60 {
        Some((hh, mm))
    } else {
        None
    }
}

pub fn in_quiet_hours(hour: u32, start: Option<u32>, end: Option<u32>) -> bool {
    let (Some(s), Some(e)) = (start, end) else {
        return false;
    };
    if s >= 24 || e >= 24 || s == e {
        return false;
    }
    if s < e {
        hour >= s && hour < e
    } else {
        hour >= s || hour < e
    }
}

pub fn create_automation(
    db: &EngineDb,
    default_cwd: &str,
    spec: CreateAutomationSpec,
) -> Result<AutomationRecord, String> {
    if spec.name.trim().is_empty() || spec.prompt.trim().is_empty() {
        return Err("name and prompt are required".to_string());
    }
    let now = chrono::Utc::now().timestamp_millis();
    let next_run_at = compute_next_run_ms(&spec.schedule_kind, &spec.schedule_value, now)?;
    let cwd = if spec.cwd.trim().is_empty() {
        default_cwd.to_string()
    } else {
        spec.cwd.trim().to_string()
    };
    let rec = AutomationRecord {
        id: format!("auto-{}", &uuid::Uuid::new_v4().to_string()[..10]),
        name: spec.name.trim().to_string(),
        prompt: spec.prompt.trim().to_string(),
        cwd,
        session_id: spec.session_id.trim().to_string(),
        schedule_kind: spec.schedule_kind.trim().to_ascii_lowercase(),
        schedule_value: spec.schedule_value.trim().to_string(),
        quiet_start_hour: spec.quiet_start_hour,
        quiet_end_hour: spec.quiet_end_hour,
        enabled: spec.enabled,
        run_count: 0,
        last_run_at: None,
        next_run_at,
        last_status: "scheduled".to_string(),
        last_output: String::new(),
        created_at: now,
    };
    db.upsert_automation(&rec)?;
    Ok(rec)
}

/// Spawn the background scheduler loop inside `sevensinsd`.
pub fn spawn_scheduler_loop(engine: Arc<NativeEngine>) {
    tokio::spawn(async move {
        let mut ticker = tokio::time::interval(Duration::from_secs(20));
        loop {
            ticker.tick().await;
            let now = chrono::Utc::now().timestamp_millis();
            let cur_hour = Local::now().hour();
            let Ok(jobs) = engine.db.list_automations() else {
                continue;
            };
            for mut job in jobs {
                if !job.enabled || job.next_run_at > now {
                    continue;
                }
                if in_quiet_hours(cur_hour, job.quiet_start_hour, job.quiet_end_hour) {
                    continue;
                }
                // Advance schedule BEFORE launching so crash/restart never double-fires same occurrence
                if job.schedule_kind == "once" {
                    job.enabled = false;
                    job.next_run_at = now;
                } else {
                    job.next_run_at =
                        compute_next_run_ms(&job.schedule_kind, &job.schedule_value, now)
                            .unwrap_or(now + 3_600_000);
                }
                job.last_run_at = Some(now);
                job.run_count = job.run_count.saturating_add(1);
                job.last_status = "running".to_string();
                let _ = engine.db.upsert_automation(&job);

                let eng = Arc::clone(&engine);
                tokio::spawn(async move {
                    let res = eng.execute_automation_job(&job).await;
                    let mut updated = job;
                    match res {
                        Ok(out) => {
                            updated.last_status = "ok".to_string();
                            updated.last_output = out.chars().take(1200).collect();
                        }
                        Err(e) => {
                            updated.last_status = "error".to_string();
                            updated.last_output = e.chars().take(800).collect();
                        }
                    }
                    let _ = eng.db.upsert_automation(&updated);
                });
            }
        }
    });
}

pub fn run_automation_tool(args: &Value, db: &EngineDb, default_cwd: &str, session_id: &str) -> crate::engine::tools::ToolExecResult {
    use crate::engine::tools::ToolExecResult;
    let action = args.get("action").and_then(Value::as_str).unwrap_or("list");
    match action {
        "list" => match db.list_automations() {
            Ok(list) if list.is_empty() => ToolExecResult::ok("schedule", "Automations", "No scheduled automations configured."),
            Ok(list) => {
                let lines: Vec<String> = list
                    .iter()
                    .map(|a| {
                        format!(
                            "- `{}` | {} | {} ({}) | enabled={} | runs={} | last={}",
                            a.id, a.name, a.schedule_kind, a.schedule_value, a.enabled, a.run_count, a.last_status
                        )
                    })
                    .collect();
                ToolExecResult::ok("schedule", format!("{} automations", list.len()), lines.join("\n"))
            }
            Err(e) => ToolExecResult::err("schedule", "Automations", e),
        },
        "create" => {
            let name = args.get("name").and_then(Value::as_str).unwrap_or("Scheduled Task");
            let prompt = args.get("prompt").and_then(Value::as_str).unwrap_or("");
            let kind = args.get("schedule_kind").and_then(Value::as_str).unwrap_or("daily");
            let val = args.get("schedule_value").and_then(Value::as_str).unwrap_or("09:00");
            let spec = CreateAutomationSpec {
                name: name.to_string(),
                prompt: prompt.to_string(),
                cwd: default_cwd.to_string(),
                session_id: session_id.to_string(),
                schedule_kind: kind.to_string(),
                schedule_value: val.to_string(),
                quiet_start_hour: args.get("quiet_start_hour").and_then(Value::as_u64).map(|v| v as u32),
                quiet_end_hour: args.get("quiet_end_hour").and_then(Value::as_u64).map(|v| v as u32),
                enabled: true,
            };
            match create_automation(db, default_cwd, spec) {
                Ok(rec) => ToolExecResult::ok(
                    "schedule",
                    format!("Scheduled '{}'", rec.name),
                    format!("Created automation `{}` ({} {}).", rec.id, rec.schedule_kind, rec.schedule_value),
                ),
                Err(e) => ToolExecResult::err("schedule", "Create automation", e),
            }
        }
        "toggle" => {
            let id = args.get("id").and_then(Value::as_str).unwrap_or("").trim();
            let enabled = args.get("enabled").and_then(Value::as_bool).unwrap_or(false);
            match db.set_automation_enabled(id, enabled) {
                Ok(true) => ToolExecResult::ok("schedule", format!("Toggle {id}"), format!("Automation `{id}` enabled={enabled}.")),
                Ok(false) => ToolExecResult::err("schedule", "Toggle automation", format!("Automation '{id}' not found.")),
                Err(e) => ToolExecResult::err("schedule", "Toggle automation", e),
            }
        }
        "delete" => {
            let id = args.get("id").and_then(Value::as_str).unwrap_or("").trim();
            match db.delete_automation(id) {
                Ok(true) => ToolExecResult::ok("schedule", format!("Deleted {id}"), format!("Deleted automation `{id}`.")),
                Ok(false) => ToolExecResult::err("schedule", "Delete automation", format!("Automation '{id}' not found.")),
                Err(e) => ToolExecResult::err("schedule", "Delete automation", e),
            }
        }
        other => ToolExecResult::err("schedule", "Automation", format!("Unsupported action: {other}")),
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn quiet_hours_handles_overnight_and_daytime_ranges() {
        assert!(in_quiet_hours(23, Some(22), Some(7)));
        assert!(in_quiet_hours(3, Some(22), Some(7)));
        assert!(!in_quiet_hours(12, Some(22), Some(7)));
        assert!(in_quiet_hours(14, Some(13), Some(15)));
        assert!(!in_quiet_hours(16, Some(13), Some(15)));
    }

    #[test]
    fn computes_interval_and_once_schedules() {
        let now = 1_700_000_000_000i64;
        assert_eq!(compute_next_run_ms("interval", "15", now).unwrap(), now + 15 * 60_000);
        assert_eq!(compute_next_run_ms("once", "+10m", now).unwrap(), now + 10 * 60_000);
    }
}
