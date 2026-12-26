use std::collections::HashMap;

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
    files, guardian,
    hub::Event,
    keys::Blob,
    push, safety,
    users::{User, normalize_username},
};

/// Uma mensagem de 4.000 caracteres pode ter 16 KB, mais o envelope da criptografia.
const MAX_PAYLOAD: usize = 24 * 1024;
/// O convite cresce com o grupo: com 50 pessoas, passa pouco de 20 KB.
const MAX_WELCOME: usize = 64 * 1024;
const MAX_MEMBERS: usize = 50;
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
pub struct Member {
    #[serde(skip)]
    chat_id: Uuid,
    #[serde(flatten)]
    #[sqlx(flatten)]
    user: User,
    admin: bool,
    delivered_id: i64,
    /// O aparelho atual não consegue abrir nada até aqui.
    skipped_id: i64,
    joined_id: i64,
}

#[derive(Serialize, sqlx::FromRow)]
pub struct Chat {
    id: Uuid,
    group: bool,
    last_id: i64,
    generation: i32,
    ready: bool,
    /// Até onde todas as outras pessoas já receberam e leram.
    peer_delivered_id: i64,
    peer_read_id: i64,
    /// Todas as pessoas, inclusive quem pergunta.
    #[sqlx(skip)]
    members: Vec<Member>,
    /// A outra pessoa de uma conversa a dois. As versões do app até a 0.7 só olham este campo.
    #[sqlx(skip)]
    #[serde(skip_serializing_if = "Option::is_none")]
    peer: Option<User>,
}

async fn load_chats(
    db: &mut PgConnection,
    user: Uuid,
    only: Option<Uuid>,
    groups: bool,
) -> Result<Vec<Chat>> {
    let mut chats: Vec<Chat> = sqlx::query_as(
        r#"SELECT c.id, c.pair_key IS NULL AS "group", c.last_id, c.generation, c.ready,
                coalesce(min(o.delivered_id), 0) AS peer_delivered_id,
                coalesce(min(o.read_id), 0) AS peer_read_id
         FROM chat_members mine
         JOIN chats c ON c.id = mine.chat_id
         LEFT JOIN chat_members o ON o.chat_id = c.id AND o.user_id <> mine.user_id
         WHERE mine.user_id = $1 AND ($2::uuid IS NULL OR c.id = $2)
           AND ($3 OR c.pair_key IS NOT NULL)
         GROUP BY c.id ORDER BY c.last_id DESC"#,
    )
    .bind(user)
    .bind(only)
    .bind(groups)
    .fetch_all(&mut *db)
    .await?;
    let members: Vec<Member> = sqlx::query_as(
        "SELECT m.chat_id, u.id, u.username, u.name,
                m.admin, m.delivered_id, m.skipped_id, m.joined_id
         FROM chat_members m JOIN users u ON u.id = m.user_id
         WHERE m.chat_id = ANY($1) ORDER BY m.joined_at, u.name, u.id",
    )
    .bind(chats.iter().map(|c| c.id).collect::<Vec<_>>())
    .fetch_all(db)
    .await?;
    let mut by_chat = HashMap::<Uuid, Vec<Member>>::new();
    for member in members {
        by_chat.entry(member.chat_id).or_default().push(member);
    }
    for chat in &mut chats {
        chat.members = by_chat.remove(&chat.id).unwrap_or_default();
        if !chat.group {
            let peer = chat.members.iter().find(|m| m.user.id != user);
            chat.peer = peer.map(|m| m.user.clone());
        }
    }
    Ok(chats)
}

async fn load_chat(db: &mut PgConnection, user: Uuid, chat: Uuid) -> Result<Chat> {
    load_chats(db, user, Some(chat), true)
        .await?
        .pop()
        .ok_or_else(chat_not_found)
}

fn chat_not_found() -> Error {
    Error::not_found("chat_not_found", "Conversa não encontrada.")
}

#[derive(Deserialize)]
pub struct Listing {
    /// As versões do app até a 0.7 não conhecem grupos e não pedem por eles.
    #[serde(default)]
    groups: bool,
}

pub async fn list(
    State(app): State<App>,
    session: Session,
    Query(listing): Query<Listing>,
) -> Result<Json<Vec<Chat>>> {
    let mut db = app.db.acquire().await?;
    let chats = load_chats(&mut db, session.user_id, None, listing.groups).await?;
    Ok(Json(chats))
}

pub async fn check_profile(db: &mut PgConnection, user: Uuid) -> Result<()> {
    let complete: bool = sqlx::query_scalar("SELECT username IS NOT NULL FROM users WHERE id = $1")
        .bind(user)
        .fetch_one(db)
        .await?;
    if complete {
        Ok(())
    } else {
        Err(Error::conflict(
            "profile_missing",
            "Complete seu perfil primeiro.",
        ))
    }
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
    check_profile(&mut tx, session.user_id).await?;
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

    if let Some((guardians, error)) = guardian::ask_contact(&mut tx, session.user_id, peer).await? {
        // O pedido fica registrado, mesmo sem a conversa abrir.
        tx.commit().await?;
        app.hub.send_all(&guardians, &Event::Guardian);
        return Err(error);
    }
    let chat = open_pair(&mut tx, session.user_id, peer).await?;
    let chat = load_chat(&mut tx, session.user_id, chat).await?;
    tx.commit().await?;
    Ok(Json(chat))
}

/// Os dois ids em ordem, para nunca haver duas conversas entre o mesmo par.
pub fn pair_key(one: Uuid, other: Uuid) -> String {
    format!("{}:{}", one.min(other), one.max(other))
}

pub async fn open_pair(db: &mut PgConnection, one: Uuid, other: Uuid) -> Result<Uuid> {
    let chat: Uuid = sqlx::query_scalar(
        "INSERT INTO chats (pair_key) VALUES ($1)
         ON CONFLICT (pair_key) DO UPDATE SET pair_key = excluded.pair_key RETURNING id",
    )
    .bind(pair_key(one, other))
    .fetch_one(&mut *db)
    .await?;
    sqlx::query(
        "INSERT INTO chat_members (chat_id, user_id) VALUES ($1, $2), ($1, $3)
         ON CONFLICT DO NOTHING",
    )
    .bind(chat)
    .bind(one)
    .bind(other)
    .execute(db)
    .await?;
    Ok(chat)
}

/// Confere a participação e devolve as outras pessoas da conversa.
pub async fn others(db: impl sqlx::PgExecutor<'_>, chat: Uuid, user: Uuid) -> Result<Vec<Uuid>> {
    let mut members: Vec<Uuid> =
        sqlx::query_scalar("SELECT user_id FROM chat_members WHERE chat_id = $1")
            .bind(chat)
            .fetch_all(db)
            .await?;
    let before = members.len();
    members.retain(|member| *member != user);
    if members.len() == before {
        return Err(chat_not_found());
    }
    Ok(members)
}

/// Apaga o que já chegou a todos os destinatários, ou que nenhum deles conseguiria abrir.
async fn purge(db: &mut PgConnection, chats: &[Uuid]) -> Result<()> {
    sqlx::query(
        "DELETE FROM envelopes e WHERE chat_id = ANY($1) AND NOT EXISTS (
             SELECT 1 FROM chat_members m
             WHERE m.chat_id = e.chat_id AND m.user_id <> e.sender_id
               AND greatest(m.delivered_id, m.skipped_id) < e.id
         )",
    )
    .bind(chats)
    .execute(db)
    .await?;
    Ok(())
}

/// Os grupos de criptografia abertos até aqui deixam de valer. A geração sempre avança,
/// para recusar também um grupo que alguém já esteja montando com os aparelhos antigos.
async fn expire_groups(db: &mut PgConnection, chats: &[Uuid]) -> Result<()> {
    sqlx::query("UPDATE chats SET ready = false, generation = generation + 1 WHERE id = ANY($1)")
        .bind(chats)
        .execute(db)
        .await?;
    Ok(())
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
    expire_groups(&mut *db, &chats).await?;
    sqlx::query(
        "UPDATE chat_members m SET skipped_id = c.last_id FROM chats c
         WHERE c.id = m.chat_id AND m.user_id = $1",
    )
    .bind(user)
    .execute(&mut *db)
    .await?;
    purge(db, &chats).await?;
    Ok(())
}

#[derive(Serialize)]
pub struct Package {
    user_id: Uuid,
    key_package: Blob,
}

#[derive(Serialize)]
pub struct Claimed {
    generation: i32,
    members: Vec<Package>,
    /// O mesmo de `members`, para as versões do app até a 0.7.
    key_package: Blob,
}

/// Entrega um pacote de chaves de cada pessoa, para abrir a próxima geração do grupo.
/// Quem está sem aparelho fica de fora até entrar de novo.
pub async fn claim(
    State(app): State<App>,
    session: Session,
    Path(chat): Path<Uuid>,
) -> Result<Json<Claimed>> {
    // A geração vem antes: se alguém entrar, sair ou trocar de aparelho no meio,
    // `open_group` recusa.
    let generation: i32 = sqlx::query_scalar("SELECT generation FROM chats WHERE id = $1")
        .bind(chat)
        .fetch_optional(&app.db)
        .await?
        .ok_or_else(chat_not_found)?;
    let mut members = Vec::new();
    for user_id in others(&app.db, chat, session.user_id).await? {
        if let Some(key_package) = claim_package(&app, user_id).await? {
            members.push(Package {
                user_id,
                key_package,
            });
        }
    }
    let key_package = members
        .first()
        .map(|m| m.key_package.clone())
        .ok_or_else(|| {
            Error::conflict(
                "peer_without_device",
                "Essa pessoa está sem aparelho conectado.",
            )
        })?;
    Ok(Json(Claimed {
        generation: generation + 1,
        members,
        key_package,
    }))
}

async fn claim_package(app: &App, user: Uuid) -> Result<Option<Blob>> {
    let package = sqlx::query_scalar(
        "DELETE FROM key_packages WHERE id = (
             SELECT k.id FROM key_packages k JOIN sessions s ON s.id = k.session_id
             WHERE s.user_id = $1 AND NOT k.last_resort
             ORDER BY k.id LIMIT 1 FOR UPDATE OF k SKIP LOCKED
         ) RETURNING data",
    )
    .bind(user)
    .fetch_optional(&app.db)
    .await?;
    if package.is_some() {
        return Ok(package);
    }
    Ok(sqlx::query_scalar(
        "SELECT k.data FROM key_packages k JOIN sessions s ON s.id = k.session_id
         WHERE s.user_id = $1 AND k.last_resort",
    )
    .bind(user)
    .fetch_optional(&app.db)
    .await?)
}

struct Locked {
    generation: i32,
    ready: bool,
    group_client_id: Option<Uuid>,
    others: Vec<Uuid>,
}

/// Um envio por vez em cada conversa: assim os ids aparecem em ordem e `after`
/// nunca pula um envelope que ainda estava sendo gravado.
async fn lock(db: &mut PgConnection, chat: Uuid, session: &Session) -> Result<Locked> {
    let (generation, ready, group_client_id) = sqlx::query_as(
        "SELECT generation, ready, group_client_id FROM chats WHERE id = $1 FOR UPDATE",
    )
    .bind(chat)
    .fetch_optional(&mut *db)
    .await?
    .ok_or_else(chat_not_found)?;
    let others = others(&mut *db, chat, session.user_id).await?;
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
        others,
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

fn check_size(payload: &Blob, max: usize) -> Result<()> {
    if (1..=max).contains(&payload.0.len()) {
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

/// Começa uma geração nova. Se várias pessoas tentarem juntas, só a primeira consegue.
pub async fn open_group(
    State(app): State<App>,
    session: Session,
    Path(chat): Path<Uuid>,
    Json(body): Json<NewGroup>,
) -> Result<StatusCode> {
    check_size(&body.welcome, MAX_WELCOME)?;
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
    app.hub
        .send_all(&locked.others, &Event::Envelope { envelope });
    Ok(StatusCode::NO_CONTENT)
}

#[derive(Deserialize)]
pub struct NewMessage {
    client_id: Uuid,
    generation: i32,
    payload: Blob,
    /// Não é algo que a pessoa precise ver logo: espera o app abrir, sem acordar o aparelho.
    #[serde(default)]
    silent: bool,
}

#[derive(Debug, Serialize)]
pub struct Sent {
    pub id: i64,
    pub sent_at: i64,
}

pub async fn send(
    State(app): State<App>,
    session: Session,
    Path(chat): Path<Uuid>,
    Json(body): Json<NewMessage>,
) -> Result<Json<Sent>> {
    post(&app, &session, chat, body).await.map(Json)
}

/// O mesmo envio, venha ele por HTTP ou pelo WebSocket.
pub async fn post(app: &App, session: &Session, chat: Uuid, body: NewMessage) -> Result<Sent> {
    check_size(&body.payload, MAX_PAYLOAD)?;
    let mut tx = app.db.begin().await?;
    let locked = lock(&mut tx, chat, session).await?;
    if !locked.ready || locked.generation != body.generation {
        return Err(Error::conflict(
            "group_stale",
            "As chaves da conversa mudaram.",
        ));
    }
    if locked.others.is_empty() {
        return Err(Error::conflict("group_empty", "Só você está no grupo."));
    }
    guardian::check_chat(&mut tx, chat, session.user_id).await?;
    let (i_blocked, blocked_me) = safety::between(&mut tx, chat, session.user_id).await?;
    if i_blocked {
        return Err(Error::conflict(
            "blocked",
            "Você bloqueou essa pessoa. Desbloqueie para escrever.",
        ));
    }
    if blocked_me {
        // Quem está bloqueado não fica sabendo: a mensagem sai, mas nunca aparece como entregue.
        let (id, sent_at) = sqlx::query_as(
            "SELECT nextval(pg_get_serial_sequence('envelopes', 'id')),
                    (extract(epoch FROM now()) * 1000)::bigint",
        )
        .fetch_one(&mut *tx)
        .await?;
        return Ok(Sent { id, sent_at });
    }
    // Quem trocou de aparelho precisa da mensagem cifrada de novo, e a cópia nova substitui
    // a antiga para quem ainda não recebeu nenhuma das duas.
    sqlx::query(
        "DELETE FROM envelopes WHERE chat_id = $1 AND client_id = $2 AND sender_id = $3
         AND kind = 'message' AND generation < $4",
    )
    .bind(chat)
    .bind(body.client_id)
    .bind(session.user_id)
    .bind(body.generation)
    .execute(&mut *tx)
    .await?;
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
        .map(|e| Sent {
            id: e.id,
            sent_at: e.sent_at,
        })
        .ok_or_else(|| Error::conflict("client_id_taken", "Tente enviar de novo."));
    };
    tx.commit().await?;
    let sent = Sent {
        id: envelope.id,
        sent_at: envelope.sent_at,
    };
    app.hub
        .send_all(&locked.others, &Event::Envelope { envelope });
    if !body.silent {
        for user in locked.others {
            push::notify(app, user, sent.id);
        }
    }
    Ok(sent)
}

#[derive(Deserialize)]
pub struct Range {
    #[serde(default)]
    after: i64,
}

/// O que as outras pessoas mandaram e ainda não chegou aqui, em ordem, no máximo 50 por vez.
pub async fn envelopes(
    State(app): State<App>,
    session: Session,
    Path(chat): Path<Uuid>,
    Query(range): Query<Range>,
) -> Result<Json<Vec<Envelope>>> {
    others(&app.db, chat, session.user_id).await?;
    let envelopes = sqlx::query_as(&format!(
        "SELECT {ENVELOPE_COLUMNS} FROM envelopes
         WHERE chat_id = $1 AND sender_id <> $3 AND id > greatest($2,
             (SELECT skipped_id FROM chat_members WHERE chat_id = $1 AND user_id = $3))
         ORDER BY id LIMIT $4"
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

/// Marca a chegada e apaga da fila o que já chegou a todos.
pub async fn receipt(
    State(app): State<App>,
    session: Session,
    Path(chat): Path<Uuid>,
    Json(body): Json<Receipt>,
) -> Result<StatusCode> {
    let mut tx = app.db.begin().await?;
    lock(&mut tx, chat, &session).await?;
    let (last_id, old_delivered, old_read): (i64, i64, i64) = sqlx::query_as(
        "SELECT c.last_id, m.delivered_id, m.read_id
         FROM chats c JOIN chat_members m ON m.chat_id = c.id
         WHERE c.id = $1 AND m.user_id = $2",
    )
    .bind(chat)
    .bind(session.user_id)
    .fetch_one(&mut *tx)
    .await?;
    // Nunca volta atrás nem passa do último envelope da conversa.
    let target = body.message_id.min(last_id);
    let delivered = old_delivered.max(target);
    let read = if body.read {
        old_read.max(target)
    } else {
        old_read
    };
    if (delivered, read) == (old_delivered, old_read) {
        return Ok(StatusCode::NO_CONTENT);
    }
    sqlx::query(
        "UPDATE chat_members SET delivered_id = $3, read_id = $4
         WHERE chat_id = $1 AND user_id = $2",
    )
    .bind(chat)
    .bind(session.user_id)
    .bind(delivered)
    .bind(read)
    .execute(&mut *tx)
    .await?;
    purge(&mut tx, &[chat]).await?;
    // Cada pessoa vê até onde todas as outras chegaram. Só interessa se eu era a última.
    let news: Vec<(Uuid, i64, i64)> = sqlx::query_as(
        "SELECT m.user_id, min(o.delivered_id), min(o.read_id)
         FROM chat_members m
         JOIN chat_members o ON o.chat_id = m.chat_id AND o.user_id <> m.user_id
         WHERE m.chat_id = $1 AND m.user_id <> $2 GROUP BY m.user_id
         HAVING min(o.delivered_id) > $3 OR min(o.read_id) > $4",
    )
    .bind(chat)
    .bind(session.user_id)
    .bind(old_delivered)
    .bind(old_read)
    .fetch_all(&mut *tx)
    .await?;
    tx.commit().await?;
    for (user, delivered_id, read_id) in news {
        app.hub.send(
            user,
            &Event::Receipt {
                chat_id: chat,
                delivered_id,
                read_id,
            },
        );
    }
    Ok(StatusCode::NO_CONTENT)
}

// Grupos

async fn find_users(db: &mut PgConnection, usernames: &[String]) -> Result<Vec<Uuid>> {
    let mut wanted: Vec<_> = usernames.iter().map(|u| normalize_username(u)).collect();
    wanted.sort();
    wanted.dedup();
    let users: Vec<Uuid> = sqlx::query_scalar("SELECT id FROM users WHERE username = ANY($1)")
        .bind(&wanted)
        .fetch_all(db)
        .await?;
    if users.len() == wanted.len() {
        Ok(users)
    } else {
        Err(Error::not_found(
            "user_not_found",
            "Não achamos ninguém com um desses usuários.",
        ))
    }
}

/// Coloca pessoas no grupo a partir do ponto atual da fila. Devolve quantas são novas.
async fn insert_members(db: &mut PgConnection, chat: Uuid, users: &[Uuid]) -> Result<u64> {
    let added = sqlx::query(
        "INSERT INTO chat_members
             (chat_id, user_id, joined_id, skipped_id, delivered_id, read_id)
         SELECT c.id, u.id, c.last_id, c.last_id, c.last_id, c.last_id
         FROM chats c, unnest($2::uuid[]) AS u(id) WHERE c.id = $1
         ON CONFLICT DO NOTHING",
    )
    .bind(chat)
    .bind(users)
    .execute(&mut *db)
    .await?
    .rows_affected();
    let total: i64 = sqlx::query_scalar("SELECT count(*) FROM chat_members WHERE chat_id = $1")
        .bind(chat)
        .fetch_one(db)
        .await?;
    if total > MAX_MEMBERS as i64 {
        return Err(Error::invalid(
            "group_full",
            "Um grupo pode ter até 50 pessoas.",
        ));
    }
    Ok(added)
}

#[derive(Deserialize)]
pub struct NewMembers {
    usernames: Vec<String>,
}

impl NewMembers {
    fn check(&self) -> Result<()> {
        if self.usernames.is_empty() {
            return Err(Error::invalid(
                "group_without_people",
                "Escolha pelo menos uma pessoa.",
            ));
        }
        if self.usernames.len() >= MAX_MEMBERS {
            return Err(Error::invalid(
                "group_full",
                "Um grupo pode ter até 50 pessoas.",
            ));
        }
        Ok(())
    }
}

/// O id vem do aparelho: repetir o pedido não cria outro grupo.
pub async fn create_group(
    State(app): State<App>,
    session: Session,
    Path(chat): Path<Uuid>,
    Json(body): Json<NewMembers>,
) -> Result<Json<Chat>> {
    body.check()?;
    let mut tx = app.db.begin().await?;
    check_profile(&mut tx, session.user_id).await?;
    guardian::check_ready(&mut tx, session.user_id).await?;
    let created = sqlx::query("INSERT INTO chats (id) VALUES ($1) ON CONFLICT (id) DO NOTHING")
        .bind(chat)
        .execute(&mut *tx)
        .await?
        .rows_affected();
    if created == 0 {
        return Ok(Json(load_chat(&mut tx, session.user_id, chat).await?));
    }
    sqlx::query("INSERT INTO chat_members (chat_id, user_id, admin) VALUES ($1, $2, true)")
        .bind(chat)
        .bind(session.user_id)
        .execute(&mut *tx)
        .await?;
    let users = find_users(&mut tx, &body.usernames).await?;
    safety::check_invites(&mut tx, session.user_id, &users).await?;
    let (free, guardians) = guardian::ask_group(&mut tx, chat, session.user_id, &users).await?;
    guardian::own_group(&mut tx, chat, session.user_id).await?;
    // Se todos dependem de um guardião, o grupo espera só com quem o criou.
    if insert_members(&mut tx, chat, &free).await? == 0 && free.len() == users.len() {
        return Err(Error::invalid(
            "group_without_people",
            "Escolha pelo menos uma pessoa além de você.",
        ));
    }
    let created = load_chat(&mut tx, session.user_id, chat).await?;
    let others = others(&mut *tx, chat, session.user_id).await?;
    tx.commit().await?;
    app.hub.send_all(&others, &Event::Members { chat_id: chat });
    app.hub.send_all(&guardians, &Event::Guardian);
    Ok(Json(created))
}

/// Trava o grupo e confere se quem pede pode mexer nos participantes.
async fn lock_group(
    db: &mut PgConnection,
    chat: Uuid,
    session: &Session,
    admin: bool,
) -> Result<Vec<Uuid>> {
    let locked = lock(&mut *db, chat, session).await?;
    let (group, is_admin): (bool, bool) = sqlx::query_as(
        "SELECT c.pair_key IS NULL, m.admin FROM chats c JOIN chat_members m ON m.chat_id = c.id
         WHERE c.id = $1 AND m.user_id = $2",
    )
    .bind(chat)
    .bind(session.user_id)
    .fetch_one(db)
    .await?;
    if !group {
        return Err(chat_not_found());
    }
    if admin && !is_admin {
        return Err(Error::Client(
            StatusCode::FORBIDDEN,
            "not_admin",
            "Só quem administra o grupo pode fazer isso.",
        ));
    }
    Ok(locked.others)
}

pub async fn add_members(
    State(app): State<App>,
    session: Session,
    Path(chat): Path<Uuid>,
    Json(body): Json<NewMembers>,
) -> Result<Json<Chat>> {
    body.check()?;
    let mut tx = app.db.begin().await?;
    lock_group(&mut tx, chat, &session, true).await?;
    guardian::check_ready(&mut tx, session.user_id).await?;
    let users = find_users(&mut tx, &body.usernames).await?;
    safety::check_invites(&mut tx, session.user_id, &users).await?;
    let (free, guardians) = guardian::ask_group(&mut tx, chat, session.user_id, &users).await?;
    let added = insert_members(&mut tx, chat, &free).await?;
    if added > 0 {
        expire_groups(&mut tx, &[chat]).await?;
    }
    let changed = load_chat(&mut tx, session.user_id, chat).await?;
    let others = others(&mut *tx, chat, session.user_id).await?;
    tx.commit().await?;
    if added > 0 {
        app.hub.send_all(&others, &Event::Members { chat_id: chat });
    }
    app.hub.send_all(&guardians, &Event::Guardian);
    Ok(Json(changed))
}

fn member_not_found() -> Error {
    Error::not_found("member_not_found", "Essa pessoa não está no grupo.")
}

/// Depois que alguém sai: apaga o grupo vazio e devolve `false`; sem ninguém administrando,
/// assume quem está há mais tempo.
pub async fn settle_group(db: &mut PgConnection, chat: Uuid) -> Result<bool> {
    let empty = sqlx::query(
        "DELETE FROM chats WHERE id = $1
         AND NOT EXISTS (SELECT 1 FROM chat_members WHERE chat_id = $1)",
    )
    .bind(chat)
    .execute(&mut *db)
    .await?
    .rows_affected();
    if empty > 0 {
        return Ok(false);
    }
    sqlx::query(
        "UPDATE chat_members SET admin = true WHERE chat_id = $1 AND user_id = (
             SELECT user_id FROM chat_members WHERE chat_id = $1 ORDER BY joined_at, user_id LIMIT 1
         ) AND NOT EXISTS (SELECT 1 FROM chat_members WHERE chat_id = $1 AND admin)",
    )
    .bind(chat)
    .execute(db)
    .await?;
    Ok(true)
}

/// Trava a conversa até o fim da transação.
pub async fn hold(db: &mut PgConnection, chat: Uuid) -> Result<()> {
    sqlx::query("SELECT 1 FROM chats WHERE id = $1 FOR UPDATE")
        .bind(chat)
        .execute(db)
        .await?;
    Ok(())
}

/// Coloca no grupo quem o guardião aprovou. Devolve quem avisar.
pub async fn admit(db: &mut PgConnection, chat: Uuid, user: Uuid) -> Result<Vec<(Uuid, Uuid)>> {
    if insert_members(db, chat, &[user]).await? == 0 {
        return Ok(vec![]);
    }
    expire_groups(db, &[chat]).await?;
    let mut people = others(&mut *db, chat, user).await?;
    people.push(user);
    Ok(people.into_iter().map(|person| (person, chat)).collect())
}

/// Tira do grupo quem o guardião não aprova. Devolve quem avisar.
pub async fn expel(db: &mut PgConnection, chat: Uuid, user: Uuid) -> Result<Vec<(Uuid, Uuid)>> {
    let removed = sqlx::query("DELETE FROM chat_members WHERE chat_id = $1 AND user_id = $2")
        .bind(chat)
        .bind(user)
        .execute(&mut *db)
        .await?
        .rows_affected();
    if removed == 0 {
        return Ok(vec![]);
    }
    let mut people = vec![(user, chat)];
    if settle_group(db, chat).await? {
        expire_groups(db, &[chat]).await?;
        purge(db, &[chat]).await?;
        files::forget_member(db, chat, user).await?;
        let left: Vec<Uuid> =
            sqlx::query_scalar("SELECT user_id FROM chat_members WHERE chat_id = $1")
                .bind(chat)
                .fetch_all(db)
                .await?;
        people.extend(left.into_iter().map(|person| (person, chat)));
    }
    Ok(people)
}

/// Tira alguém do grupo, ou sai dele quando o id é o de quem pede.
pub async fn remove_member(
    State(app): State<App>,
    session: Session,
    Path((chat, user)): Path<(Uuid, Uuid)>,
) -> Result<StatusCode> {
    let mut tx = app.db.begin().await?;
    let others = lock_group(&mut tx, chat, &session, user != session.user_id).await?;
    let removed = sqlx::query("DELETE FROM chat_members WHERE chat_id = $1 AND user_id = $2")
        .bind(chat)
        .bind(user)
        .execute(&mut *tx)
        .await?
        .rows_affected();
    if removed == 0 {
        return Err(member_not_found());
    }
    if !settle_group(&mut tx, chat).await? {
        tx.commit().await?;
        return Ok(StatusCode::NO_CONTENT);
    }
    expire_groups(&mut tx, &[chat]).await?;
    purge(&mut tx, &[chat]).await?;
    files::forget_member(&mut tx, chat, user).await?;
    tx.commit().await?;
    app.hub.send_all(&others, &Event::Members { chat_id: chat });
    Ok(StatusCode::NO_CONTENT)
}

pub async fn make_admin(
    State(app): State<App>,
    session: Session,
    Path((chat, user)): Path<(Uuid, Uuid)>,
) -> Result<StatusCode> {
    let mut tx = app.db.begin().await?;
    let others = lock_group(&mut tx, chat, &session, true).await?;
    let changed =
        sqlx::query("UPDATE chat_members SET admin = true WHERE chat_id = $1 AND user_id = $2")
            .bind(chat)
            .bind(user)
            .execute(&mut *tx)
            .await?
            .rows_affected();
    if changed == 0 {
        return Err(member_not_found());
    }
    tx.commit().await?;
    app.hub.send_all(&others, &Event::Members { chat_id: chat });
    Ok(StatusCode::NO_CONTENT)
}
