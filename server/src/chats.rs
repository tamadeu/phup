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
    keys::Blob,
    push,
    users::{User, normalize_username},
};

/// Uma mensagem de 4.000 caracteres pode ter 16 KB, mais o envelope da criptografia.
const MAX_PAYLOAD: usize = 24 * 1024;
const PAGE: i64 = 50;

/// Um item da fila de uma conversa: convite para um grupo novo ou mensagem.
#[derive(Clone, Debug, Serialize, sqlx::FromRow)]
pub struct Envelope {
    pub id: i64,
    pub chat_id: Uuid,
    pub sender_id: Uuid,
    pub client_id: Uuid,
    pub kind: String,
    pub generation: i32,
    pub payload: Blob,
    /// Milissegundos desde 1970.
    pub sent_at: i64,
}

const ENVELOPE_COLUMNS: &str = "id, chat_id, sender_id, client_id, kind, generation, payload,
    (extract(epoch FROM created_at) * 1000)::bigint AS sent_at";

#[derive(Serialize, sqlx::FromRow)]
pub struct Chat {
    #[sqlx(rename = "chat_id")]
    id: Uuid,
    #[sqlx(flatten)]
    peer: User,
    last_id: i64,
    generation: i32,
    ready: bool,
    peer_delivered_id: i64,
    peer_read_id: i64,
}

async fn load_chats(db: &mut PgConnection, user: Uuid, only: Option<Uuid>) -> Result<Vec<Chat>> {
    Ok(sqlx::query_as(
        "SELECT mine.chat_id, c.last_id, c.generation, c.ready,
                peer.delivered_id AS peer_delivered_id, peer.read_id AS peer_read_id,
                u.id, u.username, u.name
         FROM chat_members mine
         JOIN chats c ON c.id = mine.chat_id
         JOIN chat_members peer ON peer.chat_id = mine.chat_id AND peer.user_id <> mine.user_id
         JOIN users u ON u.id = peer.user_id
         WHERE mine.user_id = $1 AND ($2::uuid IS NULL OR mine.chat_id = $2)
         ORDER BY c.last_id DESC",
    )
    .bind(user)
    .bind(only)
    .fetch_all(db)
    .await?)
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

/// Quando alguém troca de aparelho ou sai: os grupos antigos não servem mais, e o que
/// esperava por essa pessoa só o aparelho antigo conseguiria abrir.
pub async fn forget_device(db: &mut PgConnection, user: Uuid) -> Result<()> {
    // Trava as conversas em ordem, para duas pessoas trocando de aparelho não se bloquearem.
    let chats: Vec<Uuid> = sqlx::query_scalar(
        "SELECT id FROM chats WHERE id IN (SELECT chat_id FROM chat_members WHERE user_id = $1)
         ORDER BY id FOR UPDATE",
    )
    .bind(user)
    .fetch_all(&mut *db)
    .await?;
    sqlx::query(
        "UPDATE chats SET ready = false, generation = generation + 1 WHERE id = ANY($1) AND ready",
    )
    .bind(&chats)
    .execute(&mut *db)
    .await?;
    sqlx::query("DELETE FROM envelopes WHERE chat_id = ANY($1) AND sender_id <> $2")
        .bind(&chats)
        .bind(user)
        .execute(&mut *db)
        .await?;
    Ok(())
}

#[derive(Serialize)]
pub struct Claimed {
    generation: i32,
    key_package: Blob,
}

/// Entrega um pacote de chaves da outra pessoa, para abrir a próxima geração do grupo.
pub async fn claim(
    State(app): State<App>,
    session: Session,
    Path(chat): Path<Uuid>,
) -> Result<Json<Claimed>> {
    let peer = peer_of(&app, chat, session.user_id).await?;
    // A geração vem antes: se o aparelho trocar no meio, `open_group` recusa.
    let generation: i32 = sqlx::query_scalar("SELECT generation FROM chats WHERE id = $1")
        .bind(chat)
        .fetch_one(&app.db)
        .await?;
    let mut package: Option<Blob> = sqlx::query_scalar(
        "DELETE FROM key_packages WHERE id = (
             SELECT k.id FROM key_packages k JOIN sessions s ON s.id = k.session_id
             WHERE s.user_id = $1 AND NOT k.last_resort
             ORDER BY k.id LIMIT 1 FOR UPDATE OF k SKIP LOCKED
         ) RETURNING data",
    )
    .bind(peer)
    .fetch_optional(&app.db)
    .await?;
    if package.is_none() {
        package = sqlx::query_scalar(
            "SELECT k.data FROM key_packages k JOIN sessions s ON s.id = k.session_id
             WHERE s.user_id = $1 AND k.last_resort",
        )
        .bind(peer)
        .fetch_optional(&app.db)
        .await?;
    }
    let key_package = package.ok_or_else(|| {
        Error::conflict(
            "peer_without_device",
            "Essa pessoa está sem aparelho conectado.",
        )
    })?;
    Ok(Json(Claimed {
        generation: generation + 1,
        key_package,
    }))
}

struct Locked {
    generation: i32,
    ready: bool,
    group_client_id: Option<Uuid>,
}

/// Um envio por vez em cada conversa: assim os ids aparecem em ordem e `after`
/// nunca pula um envelope que ainda estava sendo gravado.
async fn lock(db: &mut PgConnection, chat: Uuid, session: &Session) -> Result<Locked> {
    let (generation, ready, group_client_id) = sqlx::query_as(
        "SELECT generation, ready, group_client_id FROM chats WHERE id = $1 FOR UPDATE",
    )
    .bind(chat)
    .fetch_one(&mut *db)
    .await?;
    // A troca de aparelho usa a mesma trava: daqui em diante, a sessão continua valendo.
    let alive: bool = sqlx::query_scalar("SELECT EXISTS (SELECT 1 FROM sessions WHERE id = $1)")
        .bind(session.id)
        .fetch_one(db)
        .await?;
    if !alive {
        return Err(Error::UNAUTHORIZED);
    }
    Ok(Locked {
        generation,
        ready,
        group_client_id,
    })
}

async fn insert(
    db: &mut PgConnection,
    chat: Uuid,
    sender: Uuid,
    client_id: Uuid,
    kind: &str,
    generation: i32,
    payload: &Blob,
) -> Result<Option<Envelope>> {
    let envelope = sqlx::query_as::<_, Envelope>(&format!(
        "INSERT INTO envelopes (chat_id, sender_id, client_id, kind, generation, payload)
         VALUES ($1, $2, $3, $4, $5, $6)
         ON CONFLICT (chat_id, client_id) DO NOTHING RETURNING {ENVELOPE_COLUMNS}"
    ))
    .bind(chat)
    .bind(sender)
    .bind(client_id)
    .bind(kind)
    .bind(generation)
    .bind(payload)
    .fetch_optional(&mut *db)
    .await?;
    if let Some(envelope) = &envelope {
        sqlx::query("UPDATE chats SET last_id = $2 WHERE id = $1")
            .bind(chat)
            .bind(envelope.id)
            .execute(db)
            .await?;
    }
    Ok(envelope)
}

fn check_payload(payload: &Blob) -> Result<()> {
    if (1..=MAX_PAYLOAD).contains(&payload.0.len()) {
        Ok(())
    } else {
        Err(Error::invalid("payload_invalid", "Conteúdo inválido."))
    }
}

#[derive(Deserialize)]
pub struct NewGroup {
    client_id: Uuid,
    generation: i32,
    welcome: Blob,
}

/// Começa uma geração nova. Se as duas pessoas tentarem juntas, só a primeira consegue.
pub async fn open_group(
    State(app): State<App>,
    session: Session,
    Path(chat): Path<Uuid>,
    Json(body): Json<NewGroup>,
) -> Result<StatusCode> {
    check_payload(&body.welcome)?;
    let peer = peer_of(&app, chat, session.user_id).await?;
    let mut tx = app.db.begin().await?;
    let locked = lock(&mut tx, chat, &session).await?;
    if locked.ready
        && locked.generation == body.generation
        && locked.group_client_id == Some(body.client_id)
    {
        return Ok(StatusCode::NO_CONTENT); // reenvio do mesmo pedido
    }
    let taken = || Error::conflict("group_taken", "A conversa já tem chaves mais novas.");
    if locked.generation + 1 != body.generation {
        return Err(taken());
    }
    let envelope = insert(
        &mut tx,
        chat,
        session.user_id,
        body.client_id,
        "welcome",
        body.generation,
        &body.welcome,
    )
    .await?
    .ok_or_else(taken)?;
    sqlx::query(
        "UPDATE chats SET generation = $2, ready = true, group_client_id = $3 WHERE id = $1",
    )
    .bind(chat)
    .bind(body.generation)
    .bind(body.client_id)
    .execute(&mut *tx)
    .await?;
    tx.commit().await?;
    app.hub.send(peer, &Event::Envelope { envelope });
    Ok(StatusCode::NO_CONTENT)
}

#[derive(Deserialize)]
pub struct NewMessage {
    client_id: Uuid,
    generation: i32,
    payload: Blob,
}

#[derive(Debug, Serialize)]
pub struct Sent {
    id: i64,
    sent_at: i64,
}

pub async fn send(
    State(app): State<App>,
    session: Session,
    Path(chat): Path<Uuid>,
    Json(body): Json<NewMessage>,
) -> Result<Json<Sent>> {
    check_payload(&body.payload)?;
    let peer = peer_of(&app, chat, session.user_id).await?;
    let mut tx = app.db.begin().await?;
    let locked = lock(&mut tx, chat, &session).await?;
    if !locked.ready || locked.generation != body.generation {
        return Err(Error::conflict(
            "group_stale",
            "As chaves da conversa mudaram.",
        ));
    }
    let inserted = insert(
        &mut tx,
        chat,
        session.user_id,
        body.client_id,
        "message",
        body.generation,
        &body.payload,
    )
    .await?;
    let Some(envelope) = inserted else {
        // Reenvio de algo que ainda está na fila: devolve o original.
        return sqlx::query_as::<_, Envelope>(&format!(
            "SELECT {ENVELOPE_COLUMNS} FROM envelopes
             WHERE chat_id = $1 AND client_id = $2 AND sender_id = $3"
        ))
        .bind(chat)
        .bind(body.client_id)
        .bind(session.user_id)
        .fetch_optional(&mut *tx)
        .await?
        .map(|e| {
            Json(Sent {
                id: e.id,
                sent_at: e.sent_at,
            })
        })
        .ok_or_else(|| Error::conflict("client_id_taken", "Tente enviar de novo."));
    };
    tx.commit().await?;
    let sent = Sent {
        id: envelope.id,
        sent_at: envelope.sent_at,
    };
    app.hub.send(peer, &Event::Envelope { envelope });
    push::notify(&app, peer, sent.id);
    Ok(Json(sent))
}

#[derive(Deserialize)]
pub struct Range {
    #[serde(default)]
    after: i64,
}

/// O que a outra pessoa mandou e ainda não chegou aqui, em ordem, no máximo 50 por vez.
pub async fn envelopes(
    State(app): State<App>,
    session: Session,
    Path(chat): Path<Uuid>,
    Query(range): Query<Range>,
) -> Result<Json<Vec<Envelope>>> {
    peer_of(&app, chat, session.user_id).await?;
    let envelopes = sqlx::query_as(&format!(
        "SELECT {ENVELOPE_COLUMNS} FROM envelopes
         WHERE chat_id = $1 AND id > $2 AND sender_id <> $3 ORDER BY id LIMIT $4"
    ))
    .bind(chat)
    .bind(range.after)
    .bind(session.user_id)
    .bind(PAGE)
    .fetch_all(&app.db)
    .await?;
    Ok(Json(envelopes))
}

#[derive(Deserialize)]
pub struct Receipt {
    message_id: i64,
    /// `false`: já está guardada no aparelho. `true`: foi lida.
    read: bool,
}

/// Marca a chegada e apaga da fila o que chegou.
pub async fn receipt(
    State(app): State<App>,
    session: Session,
    Path(chat): Path<Uuid>,
    Json(body): Json<Receipt>,
) -> Result<StatusCode> {
    let peer = peer_of(&app, chat, session.user_id).await?;
    let mut tx = app.db.begin().await?;
    lock(&mut tx, chat, &session).await?;
    // Nunca volta atrás nem passa do último envelope da conversa.
    let changed = sqlx::query_as::<_, (i64, i64)>(
        "WITH target AS (SELECT least(last_id, $3) AS id FROM chats WHERE id = $1)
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
    .fetch_optional(&mut *tx)
    .await?;
    if let Some((delivered_id, read_id)) = changed {
        sqlx::query("DELETE FROM envelopes WHERE chat_id = $1 AND id <= $2 AND sender_id <> $3")
            .bind(chat)
            .bind(delivered_id)
            .bind(session.user_id)
            .execute(&mut *tx)
            .await?;
        tx.commit().await?;
        app.hub.send(
            peer,
            &Event::Receipt {
                chat_id: chat,
                delivered_id,
                read_id,
            },
        );
    }
    Ok(StatusCode::NO_CONTENT)
}
