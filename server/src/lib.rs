pub mod auth;
pub mod backup;
pub mod calls;
pub mod chats;
pub mod config;
pub mod error;
pub mod files;
pub mod hub;
pub mod keys;
pub mod mail;
pub mod moments;
pub mod push;
pub mod users;

use std::{sync::Arc, time::Duration};

use axum::{
    Router,
    extract::{DefaultBodyLimit, State},
    routing::{delete, get, post, put},
};
use sqlx::PgPool;

#[derive(Clone)]
pub struct App {
    pub db: PgPool,
    pub mailer: mail::Mailer,
    pub hub: hub::Hub,
    pub pusher: push::Pusher,
    /// Quanto esperar o recibo de quem parece conectado antes de avisar pelo Firebase.
    pub push_grace: Duration,
    pub secret: Arc<str>,
    /// Sem ele, não há chamadas.
    pub turn: Option<calls::Turn>,
    pub trust_proxy: bool,
}

pub fn router(app: App) -> Router {
    Router::new()
        .route("/health", get(health))
        .route("/v1/auth/code", post(auth::request_code))
        .route("/v1/auth/verify", post(auth::verify))
        .route("/v1/auth/logout", post(auth::logout))
        .route("/v1/me", get(users::me).put(users::update_me))
        .route("/v1/keys", get(keys::remaining).put(keys::replace))
        .route("/v1/push", put(push::register))
        .route("/v1/chats", get(chats::list).post(chats::create))
        .route(
            "/v1/chats/{id}/messages",
            get(chats::envelopes).post(chats::send),
        )
        .route("/v1/chats/{id}/claim", post(chats::claim))
        .route("/v1/chats/{id}/group", post(chats::open_group))
        .route("/v1/chats/{id}/receipt", post(chats::receipt))
        .route(
            "/v1/chats/{id}/files/{file}",
            put(files::upload)
                .get(files::download)
                .delete(files::delete)
                .layer(DefaultBodyLimit::max(files::MAX_FILE)),
        )
        .route(
            "/v1/backup",
            put(backup::save)
                .get(backup::load)
                .delete(backup::delete)
                .layer(DefaultBodyLimit::max(backup::MAX_BACKUP)),
        )
        .route(
            "/v1/moments/{id}",
            put(moments::upload)
                .get(moments::download)
                .delete(moments::delete)
                .layer(DefaultBodyLimit::max(files::MAX_FILE)),
        )
        .route("/v1/backup/info", get(backup::info))
        .route("/v1/calls/relay", get(calls::relay))
        .route("/v1/groups/{id}", put(chats::create_group))
        .route("/v1/groups/{id}/members", post(chats::add_members))
        .route(
            "/v1/groups/{id}/members/{user}",
            delete(chats::remove_member),
        )
        .route(
            "/v1/groups/{id}/members/{user}/admin",
            put(chats::make_admin),
        )
        .route("/v1/ws", get(hub::connect))
        .layer(DefaultBodyLimit::max(320 * 1024))
        .with_state(app)
}

async fn health(State(app): State<App>) -> error::Result<&'static str> {
    sqlx::query("SELECT 1").execute(&app.db).await?;
    Ok("ok")
}
