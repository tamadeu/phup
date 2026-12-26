pub mod accounts;
pub mod admin;
pub mod age;
pub mod auth;
pub mod backup;
pub mod calls;
pub mod chats;
pub mod config;
pub mod error;
pub mod files;
pub mod gifs;
pub mod guardian;
pub mod hub;
pub mod keys;
pub mod mail;
pub mod moments;
pub mod panel;
pub mod positions;
pub mod push;
pub mod safety;
pub mod users;
pub mod web;

use std::{
    sync::Arc,
    time::{Duration, Instant},
};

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
    /// Quanto esperar o recibo de quem parece conectado antes de avisar pelo Firebase ou pela Apple.
    pub push_grace: Duration,
    pub secret: Arc<str>,
    /// Sem ele, não há chamadas.
    pub turn: Option<calls::Turn>,
    /// Conta de demonstração para a equipe que revisa o app na loja: e-mail e código fixos.
    pub review: Option<(String, String)>,
    /// Sem ele, só dá para mandar GIFs da galeria e do teclado.
    pub gifs: Option<gifs::Search>,
    /// Sem ele, ninguém confirma a idade.
    pub documents: Option<age::Reader>,
    pub trust_proxy: bool,
    /// E-mails de quem administra. Vazio, o painel não existe.
    pub admins: Arc<[String]>,
    pub panel: Arc<panel::Panel>,
    pub started: Instant,
}

pub fn router(app: App) -> Router {
    Router::new()
        .route("/health", get(health))
        .route("/", get(web::home))
        .route("/u/{username}", get(web::person))
        .route("/privacidade", get(web::privacy))
        .route("/termos", get(web::terms))
        .route("/seguranca-infantil", get(web::child_safety))
        .route("/excluir-conta", get(web::delete_account))
        .route("/excluir-conta.js", get(web::delete_script))
        .route("/estilo.css", get(web::style))
        .route("/v1/account", delete(accounts::delete))
        .route("/v1/account/delete", post(accounts::delete_by_email))
        .route("/v1/blocks", get(safety::blocked))
        .route(
            "/v1/blocks/{user}",
            put(safety::block).delete(safety::unblock),
        )
        .route("/v1/reports", post(safety::report))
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
            "/v1/chats/{id}/positions/{position}",
            put(positions::update),
        )
        .route("/v1/gifs", get(gifs::search))
        .route("/v1/positions", get(positions::list))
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
        .route(
            "/v1/guardian",
            get(guardian::status).delete(guardian::leave),
        )
        .route(
            "/v1/age",
            post(age::check).layer(DefaultBodyLimit::max(age::MAX_BODY)),
        )
        .route("/v1/guardian/code", post(guardian::new_code))
        .route("/v1/wards", get(guardian::wards).post(guardian::link))
        .route(
            "/v1/wards/{id}",
            get(guardian::approvals).delete(guardian::release),
        )
        .route("/v1/wards/{id}/approvals/{approval}", put(guardian::decide))
        .route("/v1/ws", get(hub::connect))
        .route("/admin", get(panel::home))
        .route("/admin/{*path}", get(panel::file))
        .nest("/v1/admin", admin::router())
        .layer(DefaultBodyLimit::max(320 * 1024))
        .with_state(app)
}

async fn health(State(app): State<App>) -> error::Result<&'static str> {
    sqlx::query("SELECT 1").execute(&app.db).await?;
    Ok("ok")
}
