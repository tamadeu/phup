//! Guardião: o adulto que aprova os contatos e os grupos de um adolescente.
//!
//! Ele vê com quem o adolescente fala, mas não o que é dito: as mensagens seguem cifradas
//! de ponta a ponta.

use axum::{
    Json,
    extract::{Path, State},
    http::StatusCode,
};
use rand::Rng;
use serde::{Deserialize, Serialize};
use sqlx::PgConnection;
use uuid::Uuid;

use crate::{
    App,
    auth::{Session, hash_token},
    chats,
    error::{Error, Result},
    hub::Event,
    push,
    users::User,
};

const MAX_WARDS: i64 = 10;
const MAX_PENDING: i64 = 100;
/// Sem letras e números que se confundem, como O e 0.
const ALPHABET: &[u8] = b"ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
const CODE_LENGTH: usize = 8;

/// Quem depende de aprovação, na tabela `users u`.
const PROTECTED: &str = "(u.birth_date > current_date - interval '16 years'
    OR (u.guardian_id IS NOT NULL AND u.birth_date > current_date - interval '18 years'))";

fn waiting_guardian() -> Error {
    Error::conflict(
        "guardian_required",
        "Para conversar, primeiro vincule a conta de um responsável.",
    )
}

/// Quem tem menos de 16 anos e ainda não tem guardião não conversa.
pub async fn check_ready(db: &mut PgConnection, user: Uuid) -> Result<()> {
    let waiting: bool = sqlx::query_scalar(
        "SELECT coalesce(birth_date > current_date - interval '16 years', false)
             AND guardian_id IS NULL FROM users WHERE id = $1",
    )
    .bind(user)
    .fetch_one(db)
    .await?;
    if waiting {
        Err(waiting_guardian())
    } else {
        Ok(())
    }
}

/// Um lado da conversa a dois que ainda não pode falar com o outro.
#[derive(sqlx::FromRow)]
struct Barrier {
    minor_id: Uuid,
    guardian_id: Option<Uuid>,
    refused: bool,
}

async fn barriers(db: &mut PgConnection, a: Uuid, b: Uuid) -> Result<Vec<Barrier>> {
    Ok(sqlx::query_as(&format!(
        "SELECT u.id AS minor_id, u.guardian_id, coalesce(p.status = 'refused', false) AS refused
         FROM (VALUES ($1::uuid, $2::uuid), ($2, $1)) AS pair (minor, peer)
         JOIN users u ON u.id = pair.minor
         LEFT JOIN approvals p ON p.minor_id = pair.minor AND p.peer_id = pair.peer
         WHERE {PROTECTED} AND (u.guardian_id IS NULL
             OR (u.guardian_id <> pair.peer AND p.status IS DISTINCT FROM 'approved'))
         ORDER BY u.id"
    ))
    .bind(a)
    .bind(b)
    .fetch_all(db)
    .await?)
}

/// O que dizer a `me` sobre uma conversa que não pode abrir. Quem fala com um adolescente não
/// fica sabendo que ele tem guardião, nem que foi recusado.
fn explain(barriers: &[Barrier], me: Uuid) -> Error {
    match barriers.iter().find(|b| b.minor_id == me) {
        Some(mine) if mine.guardian_id.is_none() => waiting_guardian(),
        Some(mine) if mine.refused => Error::conflict(
            "contact_refused",
            "Seu guardião não aprovou esse contato. Fale com ele.",
        ),
        Some(_) => Error::conflict(
            "approval_pending",
            "Pedimos ao seu guardião para aprovar esse contato.",
        ),
        None => Error::conflict(
            "approval_pending",
            "Pedido enviado. A conversa abre quando ele for aceito.",
        ),
    }
}

/// Se os dois ainda não podem conversar, registra o pedido e devolve quem avisar e o erro.
pub async fn ask_contact(
    db: &mut PgConnection,
    me: Uuid,
    peer: Uuid,
) -> Result<Option<(Vec<Uuid>, Error)>> {
    let barriers = barriers(db, me, peer).await?;
    if barriers.is_empty() {
        return Ok(None);
    }
    let mut guardians = vec![];
    for barrier in &barriers {
        let other = if barrier.minor_id == me { peer } else { me };
        // Quem o adolescente bloqueou não chega ao guardião.
        let asked = sqlx::query(
            "INSERT INTO approvals (minor_id, peer_id, asked_by)
             SELECT $1, $2, $3
             WHERE NOT EXISTS (SELECT 1 FROM blocks WHERE user_id = $1 AND blocked_id = $2)
               AND (SELECT count(*) FROM approvals WHERE minor_id = $1 AND status = 'pending') < $4
             ON CONFLICT DO NOTHING",
        )
        .bind(barrier.minor_id)
        .bind(other)
        .bind(me)
        .bind(MAX_PENDING)
        .execute(&mut *db)
        .await?
        .rows_affected();
        if asked > 0 {
            guardians.extend(barrier.guardian_id);
        }
    }
    Ok(Some((guardians, explain(&barriers, me))))
}

/// Em uma conversa a dois, confere se os dois lados podem falar. Em grupos, só quem envia.
pub async fn check_chat(db: &mut PgConnection, chat: Uuid, me: Uuid) -> Result<()> {
    check_ready(db, me).await?;
    let peer: Option<Uuid> = sqlx::query_scalar(
        "SELECT o.user_id FROM chats c JOIN chat_members o ON o.chat_id = c.id AND o.user_id <> $2
         WHERE c.id = $1 AND c.pair_key IS NOT NULL",
    )
    .bind(chat)
    .bind(me)
    .fetch_optional(&mut *db)
    .await?;
    let Some(peer) = peer else { return Ok(()) };
    let barriers = barriers(db, me, peer).await?;
    if barriers.is_empty() {
        return Ok(());
    }
    if barriers.iter().any(|b| b.minor_id == me) {
        return Err(explain(&barriers, me));
    }
    Err(Error::conflict(
        "contact_paused",
        "Esta conversa está pausada.",
    ))
}

/// Separa quem já pode entrar no grupo e registra o pedido de quem depende do guardião.
/// Devolve também os guardiões a avisar.
pub async fn ask_group(
    db: &mut PgConnection,
    chat: Uuid,
    me: Uuid,
    users: &[Uuid],
) -> Result<(Vec<Uuid>, Vec<Uuid>)> {
    // Um adolescente só leva para um grupo quem o guardião dele já aprovou.
    for user in users.iter().filter(|user| **user != me) {
        if barriers(db, me, *user)
            .await?
            .iter()
            .any(|b| b.minor_id == me)
        {
            return Err(Error::conflict(
                "contact_not_approved",
                "Você só pode colocar em grupos pessoas que o seu guardião aprovou.",
            ));
        }
    }
    let held: Vec<(Uuid, Option<Uuid>)> = sqlx::query_as(&format!(
        "SELECT u.id, u.guardian_id FROM users u
         LEFT JOIN approvals p ON p.minor_id = u.id AND p.chat_id = $1
         WHERE u.id = ANY($2) AND u.id <> $3 AND {PROTECTED}
           AND (u.guardian_id IS NULL OR p.status IS DISTINCT FROM 'approved')
           AND NOT EXISTS (SELECT 1 FROM chat_members m WHERE m.chat_id = $1 AND m.user_id = u.id)"
    ))
    .bind(chat)
    .bind(users)
    .bind(me)
    .fetch_all(&mut *db)
    .await?;
    let mut guardians = vec![];
    for (minor, guardian) in &held {
        let asked = sqlx::query(
            "INSERT INTO approvals (minor_id, chat_id, asked_by) SELECT $1, $2, $3
             WHERE (SELECT count(*) FROM approvals WHERE minor_id = $1 AND status = 'pending') < $4
             ON CONFLICT DO NOTHING",
        )
        .bind(minor)
        .bind(chat)
        .bind(me)
        .bind(MAX_PENDING)
        .execute(&mut *db)
        .await?
        .rows_affected();
        if asked > 0 {
            guardians.extend(*guardian);
        }
    }
    let free = users
        .iter()
        .copied()
        .filter(|user| held.iter().all(|(minor, _)| minor != user))
        .collect();
    Ok((free, guardians))
}

/// Conta aos guardiões que há um pedido novo, mesmo com o app deles fechado.
pub fn alert(app: &App, mut guardians: Vec<Uuid>) {
    guardians.sort();
    guardians.dedup();
    app.hub.send_all(&guardians, &Event::Guardian);
    for guardian in guardians {
        push::notify_guardian(app, guardian);
    }
}

/// O grupo criado pelo próprio adolescente aparece para o guardião, que pode tirá-lo de lá.
pub async fn own_group(db: &mut PgConnection, chat: Uuid, user: Uuid) -> Result<()> {
    sqlx::query(&format!(
        "INSERT INTO approvals (minor_id, chat_id, asked_by, status)
         SELECT u.id, $1, u.id, 'approved' FROM users u WHERE u.id = $2 AND {PROTECTED}
         ON CONFLICT DO NOTHING"
    ))
    .bind(chat)
    .bind(user)
    .execute(db)
    .await?;
    Ok(())
}

/// Ao excluir a conta: desfaz os vínculos e devolve quem perdeu o guardião ou o adolescente.
pub async fn forget(db: &mut PgConnection, user: Uuid) -> Result<Vec<Uuid>> {
    let mut related: Vec<Uuid> = sqlx::query_scalar(
        "UPDATE users SET guardian_id = NULL, guardian_since = NULL
         WHERE guardian_id = $1 RETURNING id",
    )
    .bind(user)
    .fetch_all(&mut *db)
    .await?;
    let guardian: Option<Uuid> = sqlx::query_scalar("SELECT guardian_id FROM users WHERE id = $1")
        .bind(user)
        .fetch_one(&mut *db)
        .await?;
    related.extend(guardian);
    for table in [
        "UPDATE users SET birth_date = NULL, birth_checked_at = NULL, guardian_id = NULL, guardian_since = NULL WHERE id = $1",
        "DELETE FROM document_checks WHERE user_id = $1",
        "DELETE FROM guardian_codes WHERE minor_id = $1",
        "DELETE FROM approvals WHERE minor_id = $1 OR peer_id = $1",
    ] {
        sqlx::query(table).bind(user).execute(&mut *db).await?;
    }
    Ok(related)
}

// Do lado do adolescente

#[derive(Serialize, sqlx::FromRow)]
pub struct Status {
    /// A data de nascimento já foi verificada.
    verified: bool,
    adult: bool,
    /// Sem guardião, a conta não conversa.
    required: bool,
    #[sqlx(skip)]
    guardian: Option<User>,
    /// Dá para confirmar a idade com um documento.
    #[sqlx(skip)]
    documents: bool,
}

pub async fn status(State(app): State<App>, session: Session) -> Result<Json<Status>> {
    let mut status: Status = sqlx::query_as(
        "SELECT birth_date IS NOT NULL AS verified,
                coalesce(birth_date <= current_date - interval '18 years', false) AS adult,
                coalesce(birth_date > current_date - interval '16 years', false) AS required
         FROM users WHERE id = $1",
    )
    .bind(session.user_id)
    .fetch_one(&app.db)
    .await?;
    status.guardian = sqlx::query_as(&format!(
        "SELECT g.id, g.username, g.name FROM users u JOIN users g ON g.id = u.guardian_id
         WHERE u.id = $1 AND {PROTECTED}"
    ))
    .bind(session.user_id)
    .fetch_optional(&app.db)
    .await?;
    status.documents = app.documents.is_some();
    Ok(Json(status))
}

#[derive(Serialize)]
pub struct Code {
    code: String,
    /// Segundos até vencer.
    seconds: i64,
}

/// Um código novo substitui o anterior.
pub async fn new_code(State(app): State<App>, session: Session) -> Result<Json<Code>> {
    const SECONDS: i64 = 15 * 60;
    let code: String = {
        let mut rng = rand::rng();
        (0..CODE_LENGTH)
            .map(|_| ALPHABET[rng.random_range(0..ALPHABET.len())] as char)
            .collect()
    };
    let created = sqlx::query(
        "INSERT INTO guardian_codes (minor_id, code_hash, expires_at)
         SELECT id, $2, now() + make_interval(secs => $3) FROM users
         WHERE id = $1 AND guardian_id IS NULL
           AND birth_date > current_date - interval '18 years'
         ON CONFLICT (minor_id) DO UPDATE
         SET code_hash = excluded.code_hash, expires_at = excluded.expires_at",
    )
    .bind(session.user_id)
    .bind(hash_token(&code))
    .bind(SECONDS as f64)
    .execute(&app.db)
    .await?
    .rows_affected();
    if created == 0 {
        return Err(Error::conflict(
            "guardian_not_needed",
            "Só quem tem menos de 18 anos e ainda não tem guardião pode criar esse código.",
        ));
    }
    Ok(Json(Code {
        code,
        seconds: SECONDS,
    }))
}

/// A partir dos 16 anos, o adolescente pode desfazer o vínculo.
pub async fn leave(State(app): State<App>, session: Session) -> Result<StatusCode> {
    let mut tx = app.db.begin().await?;
    let (guardian, required): (Option<Uuid>, bool) = sqlx::query_as(
        "SELECT guardian_id, coalesce(birth_date > current_date - interval '16 years', false)
         FROM users WHERE id = $1 FOR UPDATE",
    )
    .bind(session.user_id)
    .fetch_one(&mut *tx)
    .await?;
    let Some(guardian) = guardian else {
        return Ok(StatusCode::NO_CONTENT);
    };
    if required {
        return Err(Error::conflict(
            "guardian_required",
            "Antes dos 16 anos, só o guardião pode desfazer o vínculo.",
        ));
    }
    unlink(&mut tx, session.user_id).await?;
    tx.commit().await?;
    app.hub
        .send_all(&[guardian, session.user_id], &Event::Guardian);
    Ok(StatusCode::NO_CONTENT)
}

/// As decisões já tomadas ficam, para o próximo guardião não reabrir um contato recusado.
async fn unlink(db: &mut PgConnection, minor: Uuid) -> Result<()> {
    sqlx::query("UPDATE users SET guardian_id = NULL, guardian_since = NULL WHERE id = $1")
        .bind(minor)
        .execute(db)
        .await?;
    Ok(())
}

// Do lado do guardião

#[derive(Serialize, sqlx::FromRow)]
pub struct Ward {
    #[serde(flatten)]
    #[sqlx(flatten)]
    user: User,
    pending: i64,
}

pub async fn wards(State(app): State<App>, session: Session) -> Result<Json<Vec<Ward>>> {
    let wards = sqlx::query_as(&format!(
        "SELECT u.id, u.username, u.name,
                (SELECT count(*) FROM approvals p
                 WHERE p.minor_id = u.id AND p.status = 'pending') AS pending
         FROM users u WHERE u.guardian_id = $1 AND {PROTECTED} ORDER BY u.name, u.id"
    ))
    .bind(session.user_id)
    .fetch_all(&app.db)
    .await?;
    Ok(Json(wards))
}

#[derive(Deserialize)]
pub struct NewWard {
    code: String,
    /// A pessoa declara que é responsável legal pelo adolescente.
    responsible: bool,
}

pub async fn link(
    State(app): State<App>,
    session: Session,
    Json(body): Json<NewWard>,
) -> Result<StatusCode> {
    if !body.responsible {
        return Err(Error::invalid(
            "not_responsible",
            "Só um responsável legal pode ser guardião.",
        ));
    }
    let mut tx = app.db.begin().await?;
    // Um vínculo por vez por guardião, para o limite valer com pedidos simultâneos.
    let adult: bool = sqlx::query_scalar(
        "SELECT coalesce(birth_date <= current_date - interval '18 years', false)
         FROM users WHERE id = $1 FOR NO KEY UPDATE",
    )
    .bind(session.user_id)
    .fetch_one(&mut *tx)
    .await?;
    if !adult {
        return Err(Error::conflict(
            "guardian_not_adult",
            "Para ser guardião, confirme antes que você tem 18 anos ou mais.",
        ));
    }
    let count: i64 = sqlx::query_scalar(&format!(
        "SELECT count(*) FROM users u WHERE u.guardian_id = $1 AND {PROTECTED}"
    ))
    .bind(session.user_id)
    .fetch_one(&mut *tx)
    .await?;
    if count >= MAX_WARDS {
        return Err(Error::conflict(
            "wards_full",
            "Você já é guardião de 10 pessoas.",
        ));
    }
    let code: String = body
        .code
        .chars()
        .filter(char::is_ascii_alphanumeric)
        .map(|c| c.to_ascii_uppercase())
        .collect();
    let minor: Uuid = sqlx::query_scalar(
        "DELETE FROM guardian_codes WHERE code_hash = $1 AND expires_at > now() RETURNING minor_id",
    )
    .bind(hash_token(&code))
    .fetch_optional(&mut *tx)
    .await?
    .ok_or_else(|| Error::invalid("code_wrong", "Código errado ou vencido."))?;
    let linked = sqlx::query(
        "UPDATE users SET guardian_id = $2, guardian_since = now()
         WHERE id = $1 AND guardian_id IS NULL
           AND birth_date > current_date - interval '18 years'",
    )
    .bind(minor)
    .bind(session.user_id)
    .execute(&mut *tx)
    .await?
    .rows_affected();
    if linked == 0 {
        return Err(Error::invalid("code_wrong", "Código errado ou vencido."));
    }
    // O que já existia continua, e o guardião pode recusar depois.
    sqlx::query(
        "INSERT INTO approvals (minor_id, peer_id, chat_id, status)
         SELECT $1, CASE WHEN c.pair_key IS NOT NULL THEN o.user_id END,
                CASE WHEN c.pair_key IS NULL THEN c.id END, 'approved'
         FROM chat_members m JOIN chats c ON c.id = m.chat_id
         LEFT JOIN chat_members o
             ON c.pair_key IS NOT NULL AND o.chat_id = c.id AND o.user_id <> $1
         WHERE m.user_id = $1 AND (c.pair_key IS NULL OR o.user_id <> $2)
         ON CONFLICT DO NOTHING",
    )
    .bind(minor)
    .bind(session.user_id)
    .execute(&mut *tx)
    .await?;
    tx.commit().await?;
    app.hub
        .send_all(&[minor, session.user_id], &Event::Guardian);
    Ok(StatusCode::NO_CONTENT)
}

fn ward_not_found() -> Error {
    Error::not_found("ward_not_found", "Você não é guardião dessa pessoa.")
}

/// Confere o vínculo e o trava até o fim da transação.
async fn check_ward(db: &mut PgConnection, guardian: Uuid, minor: Uuid) -> Result<()> {
    sqlx::query(&format!(
        "SELECT 1 FROM users u WHERE u.id = $1 AND u.guardian_id = $2 AND {PROTECTED}
         FOR NO KEY UPDATE"
    ))
    .bind(minor)
    .bind(guardian)
    .fetch_optional(db)
    .await?
    .map(|_| ())
    .ok_or_else(ward_not_found)
}

#[derive(sqlx::FromRow)]
struct ApprovalRow {
    id: Uuid,
    status: String,
    created_at: i64,
    peer_id: Option<Uuid>,
    chat_id: Option<Uuid>,
    asked_by: Option<Uuid>,
}

#[derive(Serialize)]
pub struct Approval {
    id: Uuid,
    status: String,
    created_at: i64,
    group: bool,
    /// O contato, ou quem está no grupo. O nome do grupo é cifrado, e o servidor não o conhece.
    people: Vec<User>,
    asked_by: Option<Uuid>,
}

/// Os pedidos, os contatos e os grupos do adolescente, com o que espera resposta primeiro.
pub async fn approvals(
    State(app): State<App>,
    session: Session,
    Path(minor): Path<Uuid>,
) -> Result<Json<Vec<Approval>>> {
    let mut tx = app.db.begin().await?;
    check_ward(&mut tx, session.user_id, minor).await?;
    let rows: Vec<ApprovalRow> = sqlx::query_as(
        "SELECT id, status, peer_id, chat_id, asked_by,
                (extract(epoch FROM created_at) * 1000)::bigint AS created_at
         FROM approvals WHERE minor_id = $1
         ORDER BY status <> 'pending', approvals.created_at DESC, id",
    )
    .bind(minor)
    .fetch_all(&mut *tx)
    .await?;
    let mut approvals = Vec::with_capacity(rows.len());
    for row in rows {
        let people = sqlx::query_as(
            "SELECT id, username, name FROM users WHERE id = $1 OR id IN (
                 SELECT user_id FROM chat_members WHERE chat_id = $2 AND user_id <> $3
             ) ORDER BY name, id",
        )
        .bind(row.peer_id)
        .bind(row.chat_id)
        .bind(minor)
        .fetch_all(&mut *tx)
        .await?;
        approvals.push(Approval {
            id: row.id,
            status: row.status,
            created_at: row.created_at,
            group: row.chat_id.is_some(),
            people,
            asked_by: row.asked_by,
        });
    }
    Ok(Json(approvals))
}

#[derive(Deserialize)]
pub struct Decision {
    approved: bool,
}

/// Aprova ou recusa. Vale também para mudar de ideia sobre um contato ou grupo já aprovado.
pub async fn decide(
    State(app): State<App>,
    session: Session,
    Path((minor, approval)): Path<(Uuid, Uuid)>,
    Json(body): Json<Decision>,
) -> Result<StatusCode> {
    let not_found = || Error::not_found("approval_not_found", "Esse pedido não existe mais.");
    let mut tx = app.db.begin().await?;
    let group: Option<Uuid> =
        sqlx::query_scalar("SELECT chat_id FROM approvals WHERE id = $1 AND minor_id = $2")
            .bind(approval)
            .bind(minor)
            .fetch_optional(&mut *tx)
            .await?
            .ok_or_else(not_found)?;
    // A conversa é travada antes da conta, na mesma ordem dos outros caminhos.
    if let Some(chat) = group {
        chats::hold(&mut tx, chat).await?;
    }
    check_ward(&mut tx, session.user_id, minor).await?;
    let peer: Option<Uuid> = sqlx::query_scalar(
        "UPDATE approvals SET status = CASE WHEN $2 THEN 'approved' ELSE 'refused' END
         WHERE id = $1 RETURNING peer_id",
    )
    .bind(approval)
    .bind(body.approved)
    .fetch_optional(&mut *tx)
    .await?
    .ok_or_else(not_found)?;
    let changed = match (group, peer) {
        (Some(chat), _) if body.approved => chats::admit(&mut tx, chat, minor).await?,
        (Some(chat), _) => chats::expel(&mut tx, chat, minor).await?,
        (None, Some(peer)) if body.approved => {
            // Se a outra pessoa também tem guardião, a conversa espera a decisão dele.
            if barriers(&mut tx, minor, peer).await?.is_empty() {
                let chat = chats::open_pair(&mut tx, minor, peer).await?;
                vec![(minor, chat), (peer, chat)]
            } else {
                vec![]
            }
        }
        (None, Some(peer)) => {
            sqlx::query(
                "DELETE FROM positions WHERE chat_id = (SELECT id FROM chats WHERE pair_key = $1)",
            )
            .bind(chats::pair_key(minor, peer))
            .execute(&mut *tx)
            .await?;
            vec![]
        }
        (None, None) => return Err(not_found()),
    };
    tx.commit().await?;
    for (user, chat_id) in changed {
        app.hub.send(user, &Event::Members { chat_id });
    }
    app.hub
        .send_all(&[minor, session.user_id], &Event::Guardian);
    Ok(StatusCode::NO_CONTENT)
}

/// O guardião deixa o vínculo. Antes dos 16 anos, a conta espera outro guardião.
pub async fn release(
    State(app): State<App>,
    session: Session,
    Path(minor): Path<Uuid>,
) -> Result<StatusCode> {
    let mut tx = app.db.begin().await?;
    check_ward(&mut tx, session.user_id, minor).await?;
    unlink(&mut tx, minor).await?;
    tx.commit().await?;
    app.hub
        .send_all(&[minor, session.user_id], &Event::Guardian);
    Ok(StatusCode::NO_CONTENT)
}
