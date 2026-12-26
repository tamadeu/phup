//! Bloquear e denunciar.

use axum::{
    Json,
    extract::{Path, State},
    http::StatusCode,
};
use serde::{Deserialize, Serialize};
use sqlx::{PgConnection, PgPool};
use uuid::Uuid;

use crate::{
    App,
    auth::Session,
    error::{Error, Result},
    users::User,
};

const REPORTS_PER_DAY: i64 = 20;
const MAX_DETAILS: usize = 1_000;
const MAX_MESSAGES: usize = 10;
const MAX_TEXT: usize = 4_000;

pub async fn blocked(State(app): State<App>, session: Session) -> Result<Json<Vec<User>>> {
    let users = sqlx::query_as(
        "SELECT u.id, u.username, u.name FROM blocks b JOIN users u ON u.id = b.blocked_id
         WHERE b.user_id = $1 ORDER BY b.created_at DESC",
    )
    .bind(session.user_id)
    .fetch_all(&app.db)
    .await?;
    Ok(Json(users))
}

fn user_not_found() -> Error {
    Error::not_found("user_not_found", "Não achamos essa pessoa.")
}

/// A pessoa bloqueada não é avisada: para ela, as mensagens só não chegam.
pub async fn block(
    State(app): State<App>,
    session: Session,
    Path(user): Path<Uuid>,
) -> Result<StatusCode> {
    if user == session.user_id {
        return Err(Error::invalid("user_is_you", "Esse usuário é você."));
    }
    let known = sqlx::query(
        "INSERT INTO blocks (user_id, blocked_id) SELECT $1, id FROM users WHERE id = $2
         ON CONFLICT (user_id, blocked_id) DO UPDATE SET blocked_id = excluded.blocked_id",
    )
    .bind(session.user_id)
    .bind(user)
    .execute(&app.db)
    .await?
    .rows_affected();
    if known == 0 {
        return Err(user_not_found());
    }
    Ok(StatusCode::NO_CONTENT)
}

pub async fn unblock(
    State(app): State<App>,
    session: Session,
    Path(user): Path<Uuid>,
) -> Result<StatusCode> {
    sqlx::query("DELETE FROM blocks WHERE user_id = $1 AND blocked_id = $2")
        .bind(session.user_id)
        .bind(user)
        .execute(&app.db)
        .await?;
    Ok(StatusCode::NO_CONTENT)
}

/// Em uma conversa a dois: se eu bloqueei a outra pessoa, e se ela me bloqueou. Em grupos, nunca.
pub async fn between(db: &mut PgConnection, chat: Uuid, me: Uuid) -> Result<(bool, bool)> {
    Ok(sqlx::query_as(
        "SELECT coalesce(bool_or(b.user_id = $2), false), coalesce(bool_or(b.blocked_id = $2), false)
         FROM chats c
         JOIN chat_members o ON o.chat_id = c.id AND o.user_id <> $2
         JOIN blocks b ON (b.user_id, b.blocked_id) IN (($2, o.user_id), (o.user_id, $2))
         WHERE c.id = $1 AND c.pair_key IS NOT NULL",
    )
    .bind(chat)
    .bind(me)
    .fetch_one(db)
    .await?)
}

/// Quem bloqueou alguém não é colocado em grupos por essa pessoa.
pub async fn check_invites(db: &mut PgConnection, me: Uuid, users: &[Uuid]) -> Result<()> {
    let refused: bool = sqlx::query_scalar(
        "SELECT EXISTS (SELECT 1 FROM blocks WHERE blocked_id = $1 AND user_id = ANY($2))",
    )
    .bind(me)
    .bind(users)
    .fetch_one(db)
    .await?;
    if refused {
        Err(Error::conflict(
            "user_unavailable",
            "Uma dessas pessoas não pode ser colocada em grupos por você.",
        ))
    } else {
        Ok(())
    }
}

#[derive(Clone, Copy, Debug, Deserialize)]
#[serde(rename_all = "snake_case")]
enum Reason {
    Spam,
    Harassment,
    Violence,
    Sexual,
    ChildSafety,
    Impersonation,
    Other,
}

impl Reason {
    fn code(self) -> &'static str {
        match self {
            Self::Spam => "spam",
            Self::Harassment => "harassment",
            Self::Violence => "violence",
            Self::Sexual => "sexual",
            Self::ChildSafety => "child_safety",
            Self::Impersonation => "impersonation",
            Self::Other => "other",
        }
    }

    fn label(self) -> &'static str {
        match self {
            Self::Spam => "Spam ou golpe",
            Self::Harassment => "Assédio ou ofensa",
            Self::Violence => "Ameaça ou violência",
            Self::Sexual => "Conteúdo sexual indesejado",
            Self::ChildSafety => "RISCO A CRIANÇA OU ADOLESCENTE",
            Self::Impersonation => "Finge ser outra pessoa",
            Self::Other => "Outro motivo",
        }
    }
}

#[derive(Deserialize, Serialize)]
struct Evidence {
    text: String,
    /// Milissegundos desde 1970, segundo o aparelho de quem denuncia.
    sent_at: i64,
}

#[derive(Deserialize)]
pub struct NewReport {
    user_id: Uuid,
    chat_id: Uuid,
    reason: Reason,
    #[serde(default)]
    details: String,
    /// Mensagens que a pessoa escolheu mostrar.
    #[serde(default)]
    messages: Vec<Evidence>,
}

pub async fn report(
    State(app): State<App>,
    session: Session,
    Json(body): Json<NewReport>,
) -> Result<StatusCode> {
    let too_long = body.details.chars().count() > MAX_DETAILS
        || body.messages.len() > MAX_MESSAGES
        || body
            .messages
            .iter()
            .any(|m| m.text.chars().count() > MAX_TEXT);
    if too_long {
        return Err(Error::invalid("report_too_long", "Denúncia longa demais."));
    }
    let mut tx = app.db.begin().await?;
    // Um por vez por pessoa, para o limite valer com pedidos simultâneos.
    let reporter: User =
        sqlx::query_as("SELECT id, username, name FROM users WHERE id = $1 FOR NO KEY UPDATE")
            .bind(session.user_id)
            .fetch_one(&mut *tx)
            .await?;
    // Só entre quem está, ou esteve ao mesmo tempo, em uma conversa. Quem saiu do grupo não aparece mais.
    let reported: User = sqlx::query_as(
        "SELECT u.id, u.username, u.name FROM users u WHERE u.id = $1 AND u.id <> $2
         AND EXISTS (SELECT 1 FROM chat_members WHERE chat_id = $3 AND user_id = $2)",
    )
    .bind(body.user_id)
    .bind(session.user_id)
    .bind(body.chat_id)
    .fetch_optional(&mut *tx)
    .await?
    .ok_or_else(user_not_found)?;
    let today: i64 = sqlx::query_scalar(
        "SELECT count(*) FROM reports
         WHERE reporter_id = $1 AND created_at > now() - interval '1 day'",
    )
    .bind(session.user_id)
    .fetch_one(&mut *tx)
    .await?;
    if today >= REPORTS_PER_DAY {
        return Err(Error::too_many(
            "reports_limit",
            "Muitas denúncias por hoje. Para algo urgente, escreva para contato@kobbo.com.br.",
        ));
    }
    let id: Uuid = sqlx::query_scalar(
        "INSERT INTO reports (reporter_id, reported_id, chat_id, reason, details, messages)
         VALUES ($1, $2, $3, $4, $5, $6) RETURNING id",
    )
    .bind(session.user_id)
    .bind(body.user_id)
    .bind(body.chat_id)
    .bind(body.reason.code())
    .bind(&body.details)
    .bind(serde_json::to_value(&body.messages)?)
    .fetch_one(&mut *tx)
    .await?;
    tx.commit().await?;

    let text = letter(id, &reporter, &reported, &body);
    let subject = format!("Denúncia no Phup: {}", body.reason.label());
    // A denúncia já está guardada: uma falha no e-mail não pode parecer uma falha para quem denuncia.
    tokio::spawn(async move {
        if let Err(error) = app.mailer.send_report(&subject, &text).await {
            tracing::error!("falha ao enviar a denúncia {id} por e-mail: {error:?}");
        }
    });
    Ok(StatusCode::NO_CONTENT)
}

fn letter(id: Uuid, reporter: &User, reported: &User, body: &NewReport) -> String {
    let who = |user: &User| {
        format!(
            "{} (@{}, {})",
            user.name.as_deref().unwrap_or("sem nome"),
            user.username.as_deref().unwrap_or("sem usuário"),
            user.id
        )
    };
    let mut text = format!(
        "Denúncia {id}\n\nMotivo: {}\nDenunciado: {}\nQuem denunciou: {}\n",
        body.reason.label(),
        who(reported),
        who(reporter),
    );
    if !body.details.trim().is_empty() {
        text += &format!("\nO que a pessoa contou:\n{}\n", body.details.trim());
    }
    if !body.messages.is_empty() {
        text +=
            "\nMensagens que ela escolheu mostrar. O servidor não tem como confirmar o conteúdo:\n";
        for message in &body.messages {
            text += &format!("- {}\n", message.text.replace('\n', "\n  "));
        }
    }
    text += &format!(
        "\nPara resolver, abra o painel, em /admin/denuncias/{id}, ou rode no servidor:\n  phup-server suspender {}\n",
        reported.username.as_deref().unwrap_or("USUARIO")
    );
    text
}

/// O bastante para reconhecer quem repete, sem guardar para sempre.
pub async fn delete_expired(db: &PgPool) -> sqlx::Result<u64> {
    let result = sqlx::query("DELETE FROM reports WHERE created_at < now() - interval '1 year'")
        .execute(db)
        .await?;
    Ok(result.rows_affected())
}
