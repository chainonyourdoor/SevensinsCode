//! Reverse-RPC Android Device Bridge over the existing authenticated `/ws` channel.
//!
//! Allows the Rust agent engine running inside Linux Droidspaces to invoke
//! native Android host capabilities (Android shell/root, device telemetry,
//! notifications, clipboard, URL launcher) directly on the phone.

use super::ToolExecResult;
use serde::{Deserialize, Serialize};
use serde_json::{json, Value};
use std::collections::HashMap;
use std::sync::atomic::{AtomicUsize, Ordering};
use std::time::Duration;
use tokio::sync::{broadcast, oneshot, watch, Mutex};

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct DeviceRpcOutcome {
    pub ok: bool,
    pub output: String,
}

pub struct DeviceBridge {
    events: broadcast::Sender<Value>,
    connected_clients: AtomicUsize,
    waiters: Mutex<HashMap<String, oneshot::Sender<DeviceRpcOutcome>>>,
}

impl DeviceBridge {
    pub fn new(events: broadcast::Sender<Value>) -> Self {
        Self {
            events,
            connected_clients: AtomicUsize::new(0),
            waiters: Mutex::new(HashMap::new()),
        }
    }

    pub fn client_connected(&self) {
        self.connected_clients.fetch_add(1, Ordering::Relaxed);
    }

    pub fn client_disconnected(&self) {
        loop {
            let cur = self.connected_clients.load(Ordering::Relaxed);
            if cur == 0
                || self
                    .connected_clients
                    .compare_exchange_weak(cur, cur - 1, Ordering::Relaxed, Ordering::Relaxed)
                    .is_ok()
            {
                break;
            }
        }
    }

    pub fn connected_count(&self) -> usize {
        self.connected_clients.load(Ordering::Relaxed)
    }

    pub async fn resolve_response(&self, call_id: &str, ok: bool, output: String) -> bool {
        let tx = self.waiters.lock().await.remove(call_id);
        if let Some(waiter) = tx {
            let _ = waiter.send(DeviceRpcOutcome { ok, output });
            true
        } else {
            false
        }
    }

    pub async fn invoke(
        &self,
        method: &str,
        params: Value,
        timeout: Duration,
        mut cancel_rx: watch::Receiver<bool>,
    ) -> Result<DeviceRpcOutcome, String> {
        if self.connected_count() == 0 {
            return Err(
                "No Android client is currently connected to WebSocket /ws to execute device tools."
                    .to_string(),
            );
        }
        let call_id = format!("drpc-{}", &uuid::Uuid::new_v4().to_string()[..12]);
        let (tx, rx) = oneshot::channel();
        self.waiters.lock().await.insert(call_id.clone(), tx);

        let _ = self.events.send(json!({
            "type": "device_rpc_request",
            "call_id": call_id,
            "method": method,
            "params": params
        }));

        let outcome = tokio::select! {
            biased;
            _ = async {
                while !*cancel_rx.borrow() {
                    if cancel_rx.changed().await.is_err() {
                        std::future::pending::<()>().await;
                    }
                }
            } => {
                self.waiters.lock().await.remove(&call_id);
                return Err("Device RPC cancelled".to_string());
            }
            res = tokio::time::timeout(timeout, rx) => {
                match res {
                    Ok(Ok(out)) => out,
                    Ok(Err(_)) => {
                        self.waiters.lock().await.remove(&call_id);
                        return Err("Android client disconnected before replying".to_string());
                    }
                    Err(_) => {
                        self.waiters.lock().await.remove(&call_id);
                        return Err(format!("Android device RPC '{method}' timed out after {}s", timeout.as_secs()));
                    }
                }
            }
        };

        Ok(outcome)
    }

    pub async fn execute_device_tool(
        &self,
        tool_name: &str,
        args: &Value,
        cancel_rx: watch::Receiver<bool>,
    ) -> ToolExecResult {
        let timeout_secs = args
            .get("timeout_secs")
            .and_then(Value::as_u64)
            .unwrap_or(30)
            .clamp(5, 180);
        let title = match tool_name {
            "android_shell" => {
                let access = args.get("access").and_then(Value::as_str).unwrap_or("normal");
                let cmd = args.get("command").and_then(Value::as_str).unwrap_or("");
                let short: String = cmd.lines().next().unwrap_or(cmd).chars().take(48).collect();
                format!("Android ({access}) $ {short}")
            }
            "android_device_info" => "Android device info".to_string(),
            "android_notify" => format!(
                "Notify: {}",
                args.get("title").and_then(Value::as_str).unwrap_or("Sevensins")
            ),
            "android_clipboard" => format!(
                "Clipboard {}",
                args.get("action").and_then(Value::as_str).unwrap_or("read")
            ),
            "android_open_url" => format!(
                "Open URL {}",
                args.get("url")
                    .and_then(Value::as_str)
                    .unwrap_or("")
                    .chars()
                    .take(40)
                    .collect::<String>()
            ),
            other => other.to_string(),
        };

        match self
            .invoke(
                tool_name,
                args.clone(),
                Duration::from_secs(timeout_secs),
                cancel_rx,
            )
            .await
        {
            Ok(res) if res.ok => ToolExecResult::ok("device", title, res.output),
            Ok(res) => ToolExecResult::err("device", title, res.output),
            Err(e) => ToolExecResult::err("device", title, e),
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[tokio::test]
    async fn device_bridge_roundtrips_request_and_response() {
        let (tx, mut rx) = broadcast::channel(8);
        let bridge = std::sync::Arc::new(DeviceBridge::new(tx));
        bridge.client_connected();

        let b_clone = std::sync::Arc::clone(&bridge);
        tokio::spawn(async move {
            let msg = rx.recv().await.unwrap();
            assert_eq!(msg["type"], "device_rpc_request");
            assert_eq!(msg["method"], "android_device_info");
            let cid = msg["call_id"].as_str().unwrap();
            assert!(b_clone.resolve_response(cid, true, "Pixel 9 Android 16".into()).await);
        });

        let (_c_tx, c_rx) = watch::channel(false);
        let res = bridge
            .execute_device_tool("android_device_info", &json!({}), c_rx)
            .await;
        assert!(res.ok);
        assert_eq!(res.output, "Pixel 9 Android 16");
    }
}
