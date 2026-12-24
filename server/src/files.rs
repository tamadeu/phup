use axum::{
    body::Bytes,
    extract::{Path, State},
    http::{StatusCode, header},
    response::IntoResponse,
};
use sqlx::{PgConnection, PgPool};
use uuid::Uuid;

use crate::{
    App,
    auth::Session,
    chats::others,
    error::{Error, Result},
};

pub const MAX_FILE: usize = 10 * 1024 * 1024;
/// Quanto uma pessoa pode ter esperando para ser baixado.
/// Cabem alguns dos maiores, de 100 MB, que o app manda em partes.
const MAX_WAITING: i64 = 500 * 1024 * 1024;

/// O id vem do aparelho: repetir o envio não duplica nem troca o arquivo.
pub async fn upload(
    State(app): State<App>,
    session: Session,
    Path((chat, file)): Path<(Uuid, Uuid)>,
    data: Bytes,
) -> Result<StatusCode> {
    if data.is_empty() {
        return Err(Error::invalid("file_empty", "Arquivo vazio."));
    }
    let waiting_for = others(&app.db, chat, session.user_id).await?;
    let mut tx = app.db.begin().await?;
    // Um envio por vez por pessoa, para o limite valer com pedidos simultâneos.
    sqlx::query("SELECT 1 FROM users WHERE id = $1 FOR NO KEY UPDATE")
        .bind(session.user_id)
        .execute(&mut *tx)
        .await?;
    let owner =
        sqlx::query_as::<_, (Uuid, Uuid)>("SELECT sender_id, chat_id FROM files WHERE id = $1")
            .bind(file)
            .fetch_optional(&mut *tx)
            .await?;
    if let Some(owner) = owner {
        return if owner == (session.user_id, chat) {
            Ok(StatusCode::NO_CONTENT)
        } else {
            Err(Error::conflict("file_taken", "Tente enviar de novo."))
        };
    }
    let waiting: i64 =
        sqlx::query_scalar("SELECT coalesce(sum(size), 0) FROM files WHERE sender_id = $1")
            .bind(session.user_id)
            .fetch_one(&mut *tx)
            .await?;
    if waiting + data.len() as i64 > MAX_WAITING {
        return Err(Error::too_many(
            "files_full",
            "Muitos arquivos esperando entrega. Eles saem quando as pessoas receberem os anteriores.",
        ));
    }
    sqlx::query(
        "INSERT INTO files (id, chat_id, sender_id, size, data, waiting)
         VALUES ($1, $2, $3, $4, $5, $6)",
    )
    .bind(file)
    .bind(chat)
    .bind(session.user_id)
    .bind(data.len() as i32)
    .bind(&data[..])
    .bind(waiting_for)
    .execute(&mut *tx)
    .await?;
    tx.commit().await?;
    Ok(StatusCode::NO_CONTENT)
}

fn gone() -> Error {
    Error::not_found("file_gone", "O arquivo não está mais disponível.")
}

pub async fn download(
    State(app): State<App>,
    session: Session,
    Path((chat, file)): Path<(Uuid, Uuid)>,
) -> Result<impl IntoResponse> {
    others(&app.db, chat, session.user_id).await?;
    let data: Vec<u8> = sqlx::query_scalar("SELECT data FROM files WHERE id = $1 AND chat_id = $2")
        .bind(file)
        .bind(chat)
        .fetch_optional(&app.db)
        .await?
        .ok_or_else(gone)?;
    Ok(([(header::CONTENT_TYPE, "application/octet-stream")], data))
}

/// Quem recebeu avisa que já guardou. O servidor apaga a cópia quando não falta ninguém.
pub async fn delete(
    State(app): State<App>,
    session: Session,
    Path((chat, file)): Path<(Uuid, Uuid)>,
) -> Result<StatusCode> {
    others(&app.db, chat, session.user_id).await?;
    let mut tx = app.db.begin().await?;
    forget(&mut tx, chat, session.user_id, Some(file)).await?;
    tx.commit().await?;
    Ok(StatusCode::NO_CONTENT)
}

/// Quem saiu do grupo não vai mais baixar nada, nem mostrar onde está.
pub async fn forget_member(db: &mut PgConnection, chat: Uuid, user: Uuid) -> Result<()> {
    sqlx::query("DELETE FROM positions WHERE chat_id = $1 AND sender_id = $2")
        .bind(chat)
        .bind(user)
        .execute(&mut *db)
        .await?;
    forget(db, chat, user, None).await
}

async fn forget(db: &mut PgConnection, chat: Uuid, user: Uuid, only: Option<Uuid>) -> Result<()> {
    let done = sqlx::query_scalar::<_, Option<Uuid>>(
        "UPDATE files SET waiting = array_remove(waiting, $2)
         WHERE chat_id = $1 AND $2 = ANY(waiting) AND ($3::uuid IS NULL OR id = $3)
         RETURNING CASE WHEN waiting = '{}' THEN id END",
    )
    .bind(chat)
    .bind(user)
    .bind(only)
    .fetch_all(&mut *db)
    .await?
    .into_iter()
    .flatten()
    .collect::<Vec<Uuid>>();
    sqlx::query("DELETE FROM files WHERE id = ANY($1)")
        .bind(done)
        .execute(db)
        .await?;
    Ok(())
}

/// Arquivos que ninguém baixou em 30 dias.
pub async fn delete_expired(db: &PgPool) -> sqlx::Result<u64> {
    let result = sqlx::query("DELETE FROM files WHERE created_at < now() - interval '30 days'")
        .execute(db)
        .await?;
    Ok(result.rows_affected())
}
