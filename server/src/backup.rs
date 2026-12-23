//! Guarda a cópia do histórico de cada pessoa. O conteúdo vem cifrado do aparelho.

use axum::{
    Json,
    body::Bytes,
    extract::State,
    http::{StatusCode, header},
    response::IntoResponse,
};
use serde::Serialize;

use crate::{
    App,
    auth::Session,
    error::{Error, Result},
};

pub const MAX_BACKUP: usize = 20 * 1024 * 1024;

#[derive(Serialize, sqlx::FromRow)]
pub struct Info {
    size: i32,
    /// Milissegundos desde 1970.
    saved_at: i64,
}

fn missing() -> Error {
    Error::not_found("backup_not_found", "Não há backup nesta conta.")
}

/// Troca a cópia anterior de uma vez: se o envio falhar no meio, ela continua lá.
pub async fn save(State(app): State<App>, session: Session, data: Bytes) -> Result<Json<Info>> {
    if data.is_empty() {
        return Err(Error::invalid("backup_empty", "Backup vazio."));
    }
    let info = sqlx::query_as(
        "INSERT INTO backups (user_id, data, size) VALUES ($1, $2, $3)
         ON CONFLICT (user_id) DO UPDATE
         SET data = excluded.data, size = excluded.size, saved_at = now()
         RETURNING size, (extract(epoch FROM saved_at) * 1000)::bigint AS saved_at",
    )
    .bind(session.user_id)
    .bind(&data[..])
    .bind(data.len() as i32)
    .fetch_one(&app.db)
    .await?;
    Ok(Json(info))
}

pub async fn info(State(app): State<App>, session: Session) -> Result<Json<Info>> {
    sqlx::query_as(
        "SELECT size, (extract(epoch FROM saved_at) * 1000)::bigint AS saved_at
         FROM backups WHERE user_id = $1",
    )
    .bind(session.user_id)
    .fetch_optional(&app.db)
    .await?
    .map(Json)
    .ok_or_else(missing)
}

pub async fn load(State(app): State<App>, session: Session) -> Result<impl IntoResponse> {
    let data: Vec<u8> = sqlx::query_scalar("SELECT data FROM backups WHERE user_id = $1")
        .bind(session.user_id)
        .fetch_optional(&app.db)
        .await?
        .ok_or_else(missing)?;
    Ok(([(header::CONTENT_TYPE, "application/octet-stream")], data))
}

pub async fn delete(State(app): State<App>, session: Session) -> Result<StatusCode> {
    sqlx::query("DELETE FROM backups WHERE user_id = $1")
        .bind(session.user_id)
        .execute(&app.db)
        .await?;
    Ok(StatusCode::NO_CONTENT)
}
