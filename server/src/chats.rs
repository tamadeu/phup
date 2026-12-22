use axum::{
    Json,
    extract::{Path, Query, State},
    http::StatusCode,
};
use serde::{Deserialize, Serialize};
use sqlx::PgConnection;
use uuid::Uuid;

use crate::{
    App,
    auth::Session,
    error::{Error, Result},
    hub::Event,
    users::{User, normalize_username},
};

const MAX_TEXT: usize = 4_000;
const PAGE: i64 = 50;

#[derive(Clone, Debug, Serialize, sqlx::FromRow)]
pub struct Message {
    pub id: i64,
    pub chat_id: Uuid,
    pub sender_id: Uuid,
    pub client_id: Uuid,
    pub text: String,
    /// Milissegundos desde 1970.
    pub sent_at: i64,
}

const MESSAGE_COLUMNS: &str = "id, chat_id, sender_id, client_id, text,
    (extract(epoch FROM created_at) * 1000)::bigint AS sent_at";

#[derive(Serialize)]
pub struct Chat {
    id: Uuid,
    peer: User,
    last_message: Option<Message>,
    unread: i64,
    read_id: i64,
    peer_delivered_id: i64,
    peer_read_id: i64,
}

#[derive(sqlx::FromRow)]
struct ChatRow {
    chat_id: Uuid,
    read_id: i64,
    unread: i64,
    peer_delivered_id: i64,
    peer_read_id: i64,
    #[sqlx(flatten)]
    peer: User,
}

async fn load_chats(db: &mut PgConnection, user: Uuid, only: Option<Uuid>) -> Result<Vec<Chat>> {
    let rows = sqlx::query_as::<_, ChatRow>(
        "SELECT mine.chat_id, mine.read_id,
                (SELECT count(*) FROM messages m
                 WHERE m.chat_id = mine.chat_id AND m.id > mine.read_id AND m.sender_id <> $1) AS unread,
                peer.delivered_id AS peer_delivered_id, peer.read_id AS peer_read_id,
                u.id, u.username, u.name
         FROM chat_members mine
         JOIN chat_members peer ON peer.chat_id = mine.chat_id AND peer.user_id <> mine.user_id
         JOIN users u ON u.id = peer.user_id
         WHERE mine.user_id = $1 AND ($2::uuid IS NULL OR mine.chat_id = $2)",
    )
    .bind(user)
    .bind(only)
    .fetch_all(&mut *db)
    .await?;
    let ids: Vec<Uuid> = rows.iter().map(|r| r.chat_id).collect();
    let mut last = sqlx::query_as::<_, Message>(&format!(
        "SELECT m.* FROM unnest($1::uuid[]) AS c(id)
         CROSS JOIN LATERAL (
             SELECT {MESSAGE_COLUMNS} FROM messages
             WHERE chat_id = c.id ORDER BY id DESC LIMIT 1
         ) m"
    ))
    .bind(&ids)
    .fetch_all(&mut *db)
    .await?
    .into_iter()
    .map(|m| (m.chat_id, m))
    .collect::<std::collections::HashMap<_, _>>();

    let mut chats: Vec<Chat> = rows
        .into_iter()
        .map(|r| Chat {
            last_message: last.remove(&r.chat_id),
            id: r.chat_id,
            peer: r.peer,
            unread: r.unread,
            read_id: r.read_id,
            peer_delivered_id: r.peer_delivered_id,
            peer_read_id: r.peer_read_id,
        })
        .collect();
    chats.sort_by_key(|c| std::cmp::Reverse(c.last_message.as_ref().map_or(i64::MAX, |m| m.id)));
    Ok(chats)
}

pub async fn list(State(app): State<App>, session: Session) -> Result<Json<Vec<Chat>>> {
    let mut db = app.db.acquire().await?;
    Ok(Json(load_chats(&mut db, session.user_id, None).await?))
}

#[derive(Deserialize)]
pub struct NewChat {
    username: String,
}

/// Abre a conversa com alguém, ou devolve a que já existe.
pub async fn create(
    State(app): State<App>,
    session: Session,
    Json(body): Json<NewChat>,
) -> Result<Json<Chat>> {
    let mut tx = app.db.begin().await?;
    let has_profile: bool =
        sqlx::query_scalar("SELECT username IS NOT NULL FROM users WHERE id = $1")
            .bind(session.user_id)
            .fetch_one(&mut *tx)
            .await?;
    if !has_profile {
        return Err(Error::conflict(
            "profile_missing",
            "Complete seu perfil primeiro.",
        ));
    }
    let peer: Uuid = sqlx::query_scalar("SELECT id FROM users WHERE username = $1")
        .bind(normalize_username(&body.username))
        .fetch_optional(&mut *tx)
        .await?
        .ok_or_else(|| {
            Error::not_found("user_not_found", "Não achamos ninguém com esse usuário.")
        })?;
    if peer == session.user_id {
        return Err(Error::invalid("user_is_you", "Esse usuário é você."));
    }

    let (a, b) = if peer < session.user_id {
        (peer, session.user_id)
    } else {
        (session.user_id, peer)
    };
    let chat: Uuid = sqlx::query_scalar(
        "INSERT INTO chats (pair_key) VALUES ($1)
         ON CONFLICT (pair_key) DO UPDATE SET pair_key = excluded.pair_key RETURNING id",
    )
    .bind(format!("{a}:{b}"))
    .fetch_one(&mut *tx)
    .await?;
    sqlx::query(
        "INSERT INTO chat_members (chat_id, user_id) VALUES ($1, $2), ($1, $3)
         ON CONFLICT DO NOTHING",
    )
    .bind(chat)
    .bind(a)
    .bind(b)
    .execute(&mut *tx)
    .await?;
    let chat = load_chats(&mut tx, session.user_id, Some(chat))
        .await?
        .pop()
        .ok_or_else(|| Error::Internal(anyhow::anyhow!("conversa recém-criada não encontrada")))?;
    tx.commit().await?;
    Ok(Json(chat))
}

/// Confere a participação e devolve o id da outra pessoa.
pub async fn peer_of(app: &App, chat: Uuid, user: Uuid) -> Result<Uuid> {
    sqlx::query_scalar(
        "SELECT peer.user_id FROM chat_members mine
         JOIN chat_members peer ON peer.chat_id = mine.chat_id AND peer.user_id <> mine.user_id
         WHERE mine.chat_id = $1 AND mine.user_id = $2",
    )
    .bind(chat)
    .bind(user)
    .fetch_optional(&app.db)
    .await?
    .ok_or_else(|| Error::not_found("chat_not_found", "Conversa não encontrada."))
}

#[derive(Deserialize)]
pub struct Range {
    /// Mensagens mais novas que esta, da mais antiga para a mais nova.
    after: Option<i64>,
    /// Mensagens mais antigas que esta. Sem `after` nem `before`, vêm as últimas.
    before: Option<i64>,
}

/// Sempre em ordem de envio, no máximo 50 por vez.
pub async fn messages(
    State(app): State<App>,
    session: Session,
    Path(chat): Path<Uuid>,
    Query(range): Query<Range>,
) -> Result<Json<Vec<Message>>> {
    peer_of(&app, chat, session.user_id).await?;
    let (filter, from) = match range.after {
        Some(after) => ("id > $2 ORDER BY id", after),
        None => ("id < $2 ORDER BY id DESC", range.before.unwrap_or(i64::MAX)),
    };
    let mut messages = sqlx::query_as::<_, Message>(&format!(
        "SELECT {MESSAGE_COLUMNS} FROM messages WHERE chat_id = $1 AND {filter} LIMIT $3"
    ))
    .bind(chat)
    .bind(from)
    .bind(PAGE)
    .fetch_all(&app.db)
    .await?;
    messages.sort_by_key(|m| m.id);
    Ok(Json(messages))
}

#[derive(Deserialize)]
pub struct NewMessage {
    client_id: Uuid,
    text: String,
}

pub async fn send(
    State(app): State<App>,
    session: Session,
    Path(chat): Path<Uuid>,
    Json(body): Json<NewMessage>,
) -> Result<Json<Message>> {
    let text = body.text.trim();
    // O PostgreSQL não guarda o caractere nulo em texto.
    if text.is_empty() || text.chars().count() > MAX_TEXT || text.contains('\0') {
        return Err(Error::invalid(
            "text_invalid",
            "A mensagem precisa ter de 1 a 4.000 caracteres.",
        ));
    }
    let peer = peer_of(&app, chat, session.user_id).await?;

    let mut tx = app.db.begin().await?;
    // Um envio por vez em cada conversa: assim os ids aparecem em ordem e
    // `after` nunca pula uma mensagem que ainda estava sendo gravada.
    sqlx::query("SELECT 1 FROM chats WHERE id = $1 FOR UPDATE")
        .bind(chat)
        .execute(&mut *tx)
        .await?;
    let inserted = sqlx::query_as::<_, Message>(&format!(
        "INSERT INTO messages (chat_id, sender_id, client_id, text) VALUES ($1, $2, $3, $4)
         ON CONFLICT (chat_id, client_id) DO NOTHING RETURNING {MESSAGE_COLUMNS}"
    ))
    .bind(chat)
    .bind(session.user_id)
    .bind(body.client_id)
    .bind(text)
    .fetch_optional(&mut *tx)
    .await?;
    let Some(message) = inserted else {
        // Reenvio de algo que já chegou: devolve o original, sem avisar ninguém de novo.
        return sqlx::query_as::<_, Message>(&format!(
            "SELECT {MESSAGE_COLUMNS} FROM messages
             WHERE chat_id = $1 AND client_id = $2 AND sender_id = $3"
        ))
        .bind(chat)
        .bind(body.client_id)
        .bind(session.user_id)
        .fetch_optional(&mut *tx)
        .await?
        .map(Json)
        .ok_or_else(|| Error::conflict("client_id_taken", "Tente enviar de novo."));
    };
    tx.commit().await?;

    let event = Event::Message {
        message: message.clone(),
    };
    app.hub.send(peer, &event);
    app.hub.send(session.user_id, &event);
    Ok(Json(message))
}

#[derive(Deserialize)]
pub struct Receipt {
    message_id: i64,
    /// `false`: só chegou ao aparelho. `true`: foi lida.
    read: bool,
}

pub async fn receipt(
    State(app): State<App>,
    session: Session,
    Path(chat): Path<Uuid>,
    Json(body): Json<Receipt>,
) -> Result<StatusCode> {
    let peer = peer_of(&app, chat, session.user_id).await?;
    // Nunca volta atrás nem passa da última mensagem da conversa.
    let changed = sqlx::query_as::<_, (i64, i64)>(
        "WITH target AS (
             SELECT coalesce(max(id), 0) AS id FROM messages WHERE chat_id = $1 AND id <= $3
         )
         UPDATE chat_members m
         SET delivered_id = greatest(m.delivered_id, target.id),
             read_id = CASE WHEN $4 THEN greatest(m.read_id, target.id) ELSE m.read_id END
         FROM target
         WHERE m.chat_id = $1 AND m.user_id = $2
           AND (m.delivered_id < target.id OR ($4 AND m.read_id < target.id))
         RETURNING m.delivered_id, m.read_id",
    )
    .bind(chat)
    .bind(session.user_id)
    .bind(body.message_id)
    .bind(body.read)
    .fetch_optional(&app.db)
    .await?;
    if let Some((delivered_id, read_id)) = changed {
        let event = Event::Receipt {
            chat_id: chat,
            user_id: session.user_id,
            delivered_id,
            read_id,
        };
        app.hub.send(peer, &event);
        // Os outros aparelhos de quem leu também zeram as não lidas.
        app.hub.send(session.user_id, &event);
    }
    Ok(StatusCode::NO_CONTENT)
}
