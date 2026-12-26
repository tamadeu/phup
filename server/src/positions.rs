//! Localização em tempo real. A posição vem cifrada do aparelho, com uma chave que só foi
//! contada, por mensagem, a quem pode ver.

use axum::{
    Json,
    extract::{Path, State},
    http::StatusCode,
};
use serde::{Deserialize, Serialize};
use sqlx::PgPool;
use uuid::Uuid;

use crate::{
    App,
    auth::Session,
    chats::others,
    error::{Error, Result},
    guardian,
    hub::Event,
    keys::Blob,
    safety,
};

const MAX_PAYLOAD: usize = 1024;
/// Oito horas, com folga para relógios que não batem.
const MAX_SECONDS: i64 = 8 * 60 * 60 + 10 * 60;
const MAX_ACTIVE: i64 = 30;

#[derive(Deserialize)]
pub struct NewPosition {
    payload: Blob,
    /// Quanto falta para o compartilhamento acabar. Só vale na primeira vez.
    seconds: i64,
}

#[derive(Serialize, sqlx::FromRow)]
pub struct Position {
    id: Uuid,
    chat_id: Uuid,
    payload: Blob,
}

pub async fn update(
    State(app): State<App>,
    session: Session,
    Path((chat, id)): Path<(Uuid, Uuid)>,
    Json(body): Json<NewPosition>,
) -> Result<StatusCode> {
    if body.payload.0.is_empty() || body.payload.0.len() > MAX_PAYLOAD {
        return Err(Error::invalid("position_invalid", "Posição inválida."));
    }
    if !(1..=MAX_SECONDS).contains(&body.seconds) {
        return Err(Error::invalid("position_time", "Tempo inválido."));
    }
    let receivers = others(&app.db, chat, session.user_id).await?;
    let mut tx = app.db.begin().await?;
    guardian::check_chat(&mut tx, chat, session.user_id).await?;
    // A pessoa bloqueada não fica sabendo: para ela, tudo segue normal.
    if safety::between(&mut tx, chat, session.user_id).await? != (false, false) {
        return Ok(StatusCode::NO_CONTENT);
    }
    let changed = sqlx::query(
        "UPDATE positions SET payload = $4
         WHERE id = $1 AND chat_id = $2 AND sender_id = $3 AND expires_at > now()",
    )
    .bind(id)
    .bind(chat)
    .bind(session.user_id)
    .bind(&body.payload)
    .execute(&mut *tx)
    .await?
    .rows_affected();
    if changed == 0 {
        // Um envio por vez por pessoa, para o limite valer com pedidos simultâneos.
        sqlx::query("SELECT 1 FROM users WHERE id = $1 FOR NO KEY UPDATE")
            .bind(session.user_id)
            .execute(&mut *tx)
            .await?;
        let active: i64 = sqlx::query_scalar(
            "SELECT count(*) FROM positions WHERE sender_id = $1 AND expires_at > now()",
        )
        .bind(session.user_id)
        .fetch_one(&mut *tx)
        .await?;
        if active >= MAX_ACTIVE {
            return Err(Error::too_many(
                "positions_full",
                "Você já compartilha sua localização em muitas conversas.",
            ));
        }
        let added = sqlx::query(
            "INSERT INTO positions (id, chat_id, sender_id, payload, expires_at)
             VALUES ($1, $2, $3, $4, now() + make_interval(secs => $5))
             ON CONFLICT (id) DO NOTHING",
        )
        .bind(id)
        .bind(chat)
        .bind(session.user_id)
        .bind(&body.payload)
        .bind(body.seconds as f64)
        .execute(&mut *tx)
        .await?
        .rows_affected();
        if added == 0 {
            // Já venceu, ou o id é de outra pessoa.
            return Err(Error::conflict(
                "position_over",
                "Este compartilhamento já acabou.",
            ));
        }
    }
    tx.commit().await?;
    let position = Position {
        id,
        chat_id: chat,
        payload: body.payload,
    };
    app.hub.send_all(&receivers, &Event::Position { position });
    Ok(StatusCode::NO_CONTENT)
}

/// O que as outras pessoas compartilham agora nas minhas conversas.
pub async fn list(State(app): State<App>, session: Session) -> Result<Json<Vec<Position>>> {
    let positions = sqlx::query_as(
        "SELECT p.id, p.chat_id, p.payload FROM positions p
         JOIN chat_members m ON m.chat_id = p.chat_id AND m.user_id = $1
         JOIN chats c ON c.id = p.chat_id
         WHERE p.sender_id <> $1 AND p.expires_at > now() AND NOT EXISTS (
             SELECT 1 FROM blocks b WHERE c.pair_key IS NOT NULL
               AND (b.user_id, b.blocked_id) IN (($1, p.sender_id), (p.sender_id, $1))
         )",
    )
    .bind(session.user_id)
    .fetch_all(&app.db)
    .await?;
    Ok(Json(positions))
}

pub async fn delete_expired(db: &PgPool) -> sqlx::Result<u64> {
    let result = sqlx::query("DELETE FROM positions WHERE expires_at < now()")
        .execute(db)
        .await?;
    Ok(result.rows_affected())
}
