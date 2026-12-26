use std::{
    net::SocketAddr,
    time::{Duration, Instant},
};

use anyhow::Context;
use phup_server::{
    App, accounts, admin, age, config::Config, files, hub::Hub, mail::Mailer, moments,
    panel::Panel, positions, push, router, safety,
};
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
    if let [_, command, username] = &std::env::args().collect::<Vec<_>>()[..] {
        accounts::moderate(&db, command, username).await?;
        println!("feito: {command} {username}");
        return Ok(());
    }

    if config.fcm.is_none() {
        tracing::warn!("sem FCM_SERVICE_ACCOUNT: as notificações do Android estão desligadas");
    }
    if config.apns.is_none() {
        tracing::info!("sem APNS_KEY: as notificações do iPhone estão desligadas");
    }
    let pusher = push::Pusher::new(
        config
            .fcm
            .map(|account| push::Fcm::new(&account))
            .transpose()?,
        config.apns.map(push::Apns::new).transpose()?,
    );
    if config.turn.is_none() {
        tracing::warn!("sem TURN_SECRET e TURN_HOST: as chamadas estão desligadas");
    }
    let cleaner = db.clone();
    tokio::spawn(async move {
        let mut hourly = tokio::time::interval(Duration::from_secs(60 * 60));
        loop {
            hourly.tick().await;
            if let Err(error) = files::delete_expired(&cleaner).await {
                tracing::warn!("falha ao apagar arquivos vencidos: {error:?}");
            }
            if let Err(error) = safety::delete_expired(&cleaner).await {
                tracing::warn!("falha ao apagar denúncias antigas: {error:?}");
            }
            if let Err(error) = admin::delete_expired(&cleaner).await {
                tracing::warn!("falha ao apagar dados antigos do painel: {error:?}");
            }
            if let Err(error) = positions::delete_expired(&cleaner).await {
                tracing::warn!("falha ao apagar posições vencidas: {error:?}");
            }
            if let Err(error) = age::delete_expired(&cleaner).await {
                tracing::warn!("falha ao apagar tentativas de documento: {error:?}");
            }
            if let Err(error) = moments::delete_expired(&cleaner).await {
                tracing::warn!("falha ao apagar momentos vencidos: {error:?}");
            }
        }
    });
    let counter = db.clone();
    tokio::spawn(async move {
        let mut often = tokio::time::interval(Duration::from_secs(5 * 60));
        loop {
            often.tick().await;
            if let Err(error) = admin::count_active(&counter).await {
                tracing::warn!("falha ao contar as contas ativas: {error:?}");
            }
        }
    });
    let panel = if config.admins.is_empty() {
        tracing::info!("sem ADMIN_EMAILS: o painel de administração está desligado");
        Panel::default()
    } else {
        Panel::load(&config.admin_dir).context("não foi possível abrir as páginas do painel")?
    };
    let app = App {
        admins: config.admins.into(),
        panel: panel.into(),
        started: Instant::now(),
        db,
        mailer: Mailer::new(config.mail)?,
        hub: Hub::default(),
        pusher,
        push_grace: Duration::from_secs(5),
        secret: config.secret.into(),
        turn: config.turn,
        review: config.review,
        gifs: config.gifs,
        documents: config
            .documents
            .map(|(url, key)| age::Reader::new(url, key))
            .transpose()?,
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
