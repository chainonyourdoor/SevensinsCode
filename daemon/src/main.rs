mod acp_client;
mod agy;
mod auth;
mod config;
mod ecosystem;
mod engine;
mod infinite;
mod profiles;
mod providers;
mod pty;
mod routes;
mod types;
mod workspace;

use crate::auth::AuthToken;
use crate::config::{DaemonPaths, DAEMON_VERSION};
use crate::engine::NativeEngine;
use crate::pty::PtyManager;
use crate::routes::{build_router, AppState};
use std::net::SocketAddr;
use tokio::sync::broadcast;
use tracing::info;

#[tokio::main]
async fn main() {
    tracing_subscriber::fmt()
        .with_env_filter(
            std::env::var("RUST_LOG").unwrap_or_else(|_| "sevensinscoded=info".to_string()),
        )
        .init();

    #[allow(deprecated)]
    let _ = rustls::crypto::ring::default_provider().install_default();

    let paths = DaemonPaths::from_env();
    if let Err(e) = paths.ensure_dirs() {
        eprintln!("Failed initializing SevensinsCode dirs: {e}");
        std::process::exit(1);
    }

    let token = match AuthToken::load_or_create(&paths.token_file) {
        Ok(t) => t,
        Err(e) => {
            eprintln!("Failed loading auth token: {e}");
            std::process::exit(1);
        }
    };

    let bind = std::env::var("SEVENSINSCODE_BIND").unwrap_or_else(|_| "0.0.0.0:8900".to_string());
    let container_name = std::env::var("SEVENSINSCODE_CONTAINER_NAME").unwrap_or_default();
    let instance_id = uuid::Uuid::new_v4().to_string();

    let http = reqwest::Client::builder()
        .user_agent(format!("SevensinsCode/{DAEMON_VERSION}"))
        .http1_only()
        .tcp_nodelay(true)
        .tcp_keepalive(Some(std::time::Duration::from_secs(20)))
        .pool_idle_timeout(Some(std::time::Duration::from_secs(120)))
        .connect_timeout(std::time::Duration::from_secs(30))
        .build()
        .expect("reqwest client");

    let (events, _) = broadcast::channel(512);
    let engine = match NativeEngine::new(paths.clone(), http.clone(), events.clone()) {
        Ok(e) => e,
        Err(e) => {
            eprintln!("Failed starting SevensinsCode Native Engine: {e}");
            std::process::exit(1);
        }
    };
    engine.start_background_services();

    let pty = PtyManager::new(paths.clone());

    let state = AppState {
        paths,
        engine,
        pty,
        http,
        events,
        container_name,
        bind_addr: bind.clone(),
        instance_id,
        tool_jobs: std::sync::Arc::new(std::sync::Mutex::new(std::collections::HashMap::new())),
        pkg_lock: std::sync::Arc::new(tokio::sync::Mutex::new(())),
        agy_oauth: crate::agy::AgyOAuthManager::default(),
    };

    let app = build_router(state, token);
    let addr: SocketAddr = bind
        .parse()
        .unwrap_or_else(|_| SocketAddr::from(([0, 0, 0, 0], 8900)));

    info!("sevensinscoded v{DAEMON_VERSION} listening on http://{addr}");
    let listener = tokio::net::TcpListener::bind(addr)
        .await
        .expect("Failed binding listen socket");

    axum::serve(listener, app).await.expect("HTTP server failed");
}
