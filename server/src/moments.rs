//! Guarda as fotos dos Momentos por 24 horas. O conteúdo vem cifrado do aparelho.

use axum::{
    body::Bytes,
    extract::{Path, State},
    http::{StatusCode, header},
    response::IntoResponse,
};
use sqlx::PgPool;
use uuid::Uuid;

use crate::{
    App,
    auth::Session,
    error::{Error, Result},
};

const MAX_ACTIVE: i64 = 30;

/// O id vem do aparelho: repetir o envio não duplica nem troca a foto.
pub async fn upload(
    State(app): State<App>,
    session: Session,
    Path(id): Path<Uuid>,
    data: Bytes,
) -> Result<StatusCode> {
    if data.is_empty() {
        return Err(Error::invalid("file_empty", "Arquivo vazio."));
    }
    let mut tx = app.db.begin().await?;
    // Um envio por vez por pessoa, para o limite valer com pedidos simultâneos.
    sqlx::query("SELECT 1 FROM users WHERE id = $1 FOR NO KEY UPDATE")
        .bind(session.user_id)
        .execute(&mut *tx)
        .await?;
    let owner: Option<Uuid> = sqlx::query_scalar("SELECT owner_id FROM moments WHERE id = $1")
        .bind(id)
        .fetch_optional(&mut *tx)
        .await?;
    match owner {
        Some(owner) if owner == session.user_id => return Ok(StatusCode::NO_CONTENT),
        Some(_) => return Err(Error::conflict("file_taken", "Tente enviar de novo.")),
        None => {}
    }
    let active: i64 = sqlx::query_scalar(
        "SELECT count(*) FROM moments
         WHERE owner_id = $1 AND created_at > now() - interval '24 hours'",
    )
    .bind(session.user_id)
    .fetch_one(&mut *tx)
    .await?;
    if active >= MAX_ACTIVE {
        return Err(Error::too_many(
            "moments_full",
            "Você já tem 30 momentos nas últimas 24 horas.",
        ));
    }
    sqlx::query("INSERT INTO moments (id, owner_id, data) VALUES ($1, $2, $3)")
        .bind(id)
        .bind(session.user_id)
        .bind(&data[..])
        .execute(&mut *tx)
        .await?;
    tx.commit().await?;
    Ok(StatusCode::NO_CONTENT)
}

/// Quem sabe o id recebeu a chave em uma mensagem. Para os outros, seriam só bytes cifrados.
pub async fn download(
    State(app): State<App>,
    _session: Session,
    Path(id): Path<Uuid>,
) -> Result<impl IntoResponse> {
    let data: Vec<u8> = sqlx::query_scalar(
        "SELECT data FROM moments WHERE id = $1 AND created_at > now() - interval '24 hours'",
    )
    .bind(id)
    .fetch_optional(&app.db)
    .await?
    .ok_or_else(|| Error::not_found("file_gone", "Este momento não está mais disponível."))?;
    Ok(([(header::CONTENT_TYPE, "application/octet-stream")], data))
}

pub async fn delete(
    State(app): State<App>,
    session: Session,
    Path(id): Path<Uuid>,
) -> Result<StatusCode> {
    sqlx::query("DELETE FROM moments WHERE id = $1 AND owner_id = $2")
        .bind(id)
        .bind(session.user_id)
        .execute(&app.db)
        .await?;
    Ok(StatusCode::NO_CONTENT)
}

pub async fn delete_expired(db: &PgPool) -> sqlx::Result<u64> {
    let result = sqlx::query("DELETE FROM moments WHERE created_at < now() - interval '24 hours'")
        .execute(db)
        .await?;
    Ok(result.rows_affected())
}
