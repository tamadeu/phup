use std::net::SocketAddr;

use anyhow::Context;
use phup_server::{App, config::Config, hub::Hub, mail::Mailer, router};
use sqlx::postgres::PgPoolOptions;
use tokio::{net::TcpListener, signal::unix};
use tracing_subscriber::EnvFilter;

#[tokio::main]
async fn main() -> anyhow::Result<()> {
    tracing_subscriber::fmt()
        .with_env_filter(EnvFilter::try_from_default_env().unwrap_or_else(|_| "info".into()))
        .init();
    let config = Config::from_env()?;
    let db = PgPoolOptions::new()
        .max_connections(10)
        .connect(&config.database_url)
        .await
        .context("não foi possível conectar ao PostgreSQL")?;
    sqlx::migrate!().run(&db).await?;

    let app = App {
        db,
        mailer: Mailer::new(config.mail)?,
        hub: Hub::default(),
        secret: config.secret.into(),
        trust_proxy: config.trust_proxy,
    };
    let listener = TcpListener::bind(("0.0.0.0", config.port)).await?;
    tracing::info!("Phup ouvindo na porta {}", config.port);
    let service = router(app).into_make_service_with_connect_info::<SocketAddr>();
    // Encerra sem esperar os WebSockets, que ficam abertos por tempo indefinido.
    tokio::select! {
        result = axum::serve(listener, service) => result?,
        () = shutdown() => tracing::info!("encerrando"),
    }
    Ok(())
}

async fn shutdown() {
    let mut term = unix::signal(unix::SignalKind::terminate()).expect("sinal SIGTERM");
    tokio::select! {
        _ = term.recv() => {}
        _ = tokio::signal::ctrl_c() => {}
    }
}
