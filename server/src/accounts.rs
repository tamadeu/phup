//! Excluir a conta, pelo app ou pelo site, e suspender quem descumpre os termos.

use anyhow::{Context, bail};
use axum::{Json, extract::State, http::StatusCode};
use hmac::{Hmac, Mac};
use serde::Deserialize;
use sha2::Sha256;
use sqlx::{PgConnection, PgPool};
use uuid::Uuid;

use crate::{
    App, auth,
    auth::Session,
    chats,
    error::{Error, Result},
    files, guardian,
    hub::Event,
    users::normalize_username,
};

pub fn suspended() -> Error {
    Error::Client(
        StatusCode::FORBIDDEN,
        "suspended",
        "Esta conta foi suspensa por descumprir os termos de uso. Para contestar, escreva para contato@kobbo.com.br.",
    )
}

fn email_hash(secret: &str, email: &str) -> String {
    let mut mac = <Hmac<Sha256> as Mac>::new_from_slice(secret.as_bytes())
        .expect("HMAC aceita chave de qualquer tamanho");
    mac.update(b"suspenso:");
    mac.update(email.as_bytes());
    hex::encode(mac.finalize().into_bytes())
}

pub async fn check_suspended(db: &mut PgConnection, secret: &str, email: &str) -> Result<()> {
    let blocked: bool = sqlx::query_scalar(
        "SELECT EXISTS (SELECT 1 FROM users WHERE email = $1 AND suspended_at IS NOT NULL)
             OR EXISTS (SELECT 1 FROM suspended_emails WHERE email_hash = $2)",
    )
    .bind(email)
    .bind(email_hash(secret, email))
    .fetch_one(db)
    .await?;
    if blocked { Err(suspended()) } else { Ok(()) }
}

/// De dentro do app, com a sessão aberta.
pub async fn delete(State(app): State<App>, session: Session) -> Result<StatusCode> {
    erase(&app, session.user_id).await?;
    Ok(StatusCode::NO_CONTENT)
}

#[derive(Deserialize)]
pub struct Confirmation {
    email: String,
    code: String,
}

/// Pelo site, para quem não tem mais o app: o código enviado ao e-mail prova de quem é a conta.
pub async fn delete_by_email(
    State(app): State<App>,
    Json(body): Json<Confirmation>,
) -> Result<StatusCode> {
    let email = auth::spend_code(&app, &body.email, &body.code).await?;
    let user: Option<Uuid> = sqlx::query_scalar("SELECT id FROM users WHERE email = $1")
        .bind(email)
        .fetch_optional(&app.db)
        .await?;
    let user =
        user.ok_or_else(|| Error::not_found("no_account", "Não existe conta com esse e-mail."))?;
    erase(&app, user).await?;
    Ok(StatusCode::NO_CONTENT)
}

async fn erase(app: &App, user: Uuid) -> Result<()> {
    let mut tx = app.db.begin().await?;
    // Trava as conversas da pessoa e aposenta as chaves que o aparelho dela conhece.
    chats::forget_device(&mut tx, user).await?;
    let groups: Vec<Uuid> = sqlx::query_scalar(
        "SELECT c.id FROM chats c JOIN chat_members m ON m.chat_id = c.id
         WHERE m.user_id = $1 AND c.pair_key IS NULL ORDER BY c.id",
    )
    .bind(user)
    .fetch_all(&mut *tx)
    .await?;
    let mut peers: Vec<(Uuid, Uuid)> = sqlx::query_as(
        "SELECT o.chat_id, o.user_id FROM chat_members m
         JOIN chat_members o ON o.chat_id = m.chat_id AND o.user_id <> m.user_id
         WHERE m.user_id = $1",
    )
    .bind(user)
    .fetch_all(&mut *tx)
    .await?;
    peers.sort();
    for group in groups {
        sqlx::query("DELETE FROM chat_members WHERE chat_id = $1 AND user_id = $2")
            .bind(group)
            .bind(user)
            .execute(&mut *tx)
            .await?;
        files::forget_member(&mut tx, group, user).await?;
        chats::settle_group(&mut tx, group).await?;
    }
    for table in [
        "DELETE FROM envelopes WHERE sender_id = $1",
        "DELETE FROM files WHERE sender_id = $1",
        "DELETE FROM moments WHERE owner_id = $1",
        "DELETE FROM positions WHERE sender_id = $1",
        "DELETE FROM backups WHERE user_id = $1",
        "DELETE FROM sessions WHERE user_id = $1",
        "DELETE FROM blocks WHERE user_id = $1 OR blocked_id = $1",
        "UPDATE reports SET reporter_id = NULL WHERE reporter_id = $1",
    ] {
        sqlx::query(table).bind(user).execute(&mut *tx).await?;
    }
    let related = guardian::forget(&mut tx, user).await?;
    let (email, was_suspended): (Option<String>, bool) = sqlx::query_as(
        "SELECT email, suspended_at IS NOT NULL FROM users WHERE id = $1 FOR UPDATE",
    )
    .bind(user)
    .fetch_one(&mut *tx)
    .await?;
    if let Some(email) = email {
        if was_suspended {
            sqlx::query(
                "INSERT INTO suspended_emails (email_hash) VALUES ($1) ON CONFLICT DO NOTHING",
            )
            .bind(email_hash(&app.secret, &email))
            .execute(&mut *tx)
            .await?;
        }
        for table in [
            "DELETE FROM login_codes WHERE email = $1",
            "DELETE FROM login_requests WHERE email = $1",
        ] {
            sqlx::query(table).bind(&email).execute(&mut *tx).await?;
        }
    }
    sqlx::query(
        "UPDATE users SET email = NULL, username = NULL, name = 'Conta excluída',
             terms = NULL, terms_at = NULL WHERE id = $1",
    )
    .bind(user)
    .execute(&mut *tx)
    .await?;
    tx.commit().await?;
    app.hub.close(user, None);
    app.hub.send_all(&related, &Event::Guardian);
    for (chat_id, peer) in peers {
        app.hub.send(peer, &Event::Members { chat_id });
    }
    Ok(())
}

/// `phup-server suspender usuario` e `phup-server reativar usuario`.
pub async fn moderate(db: &PgPool, command: &str, username: &str) -> anyhow::Result<()> {
    let suspend = match command {
        "suspender" => true,
        "reativar" => false,
        _ => bail!("use: phup-server suspender usuario | phup-server reativar usuario"),
    };
    let mut tx = db.begin().await?;
    let user: Uuid = sqlx::query_scalar("SELECT id FROM users WHERE username = $1")
        .bind(normalize_username(username))
        .fetch_optional(&mut *tx)
        .await?
        .context("não existe ninguém com esse usuário")?;
    set_suspended(&mut tx, user, suspend)
        .await
        .map_err(|e| anyhow::anyhow!("{e:?}"))?;
    tx.commit().await?;
    Ok(())
}

/// Suspender também tira a pessoa do aparelho e apaga o que ela tem no ar.
pub async fn set_suspended(db: &mut PgConnection, user: Uuid, suspend: bool) -> Result<()> {
    if suspend {
        disconnect(db, user).await?;
        for table in [
            "DELETE FROM moments WHERE owner_id = $1",
            "DELETE FROM positions WHERE sender_id = $1",
        ] {
            sqlx::query(table).bind(user).execute(&mut *db).await?;
        }
    }
    sqlx::query("UPDATE users SET suspended_at = CASE WHEN $2 THEN now() END WHERE id = $1")
        .bind(user)
        .bind(suspend)
        .execute(db)
        .await?;
    Ok(())
}

/// Encerra a sessão da pessoa. Quem chama ainda precisa derrubar a conexão aberta, no [`crate::hub::Hub`].
pub async fn disconnect(db: &mut PgConnection, user: Uuid) -> Result<()> {
    chats::forget_device(db, user).await?;
    sqlx::query("DELETE FROM sessions WHERE user_id = $1")
        .bind(user)
        .execute(db)
        .await?;
    Ok(())
}
