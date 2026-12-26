use std::net::SocketAddr;

use axum::{
    Json,
    extract::{ConnectInfo, FromRequestParts, State},
    http::{HeaderMap, StatusCode, header::AUTHORIZATION, request::Parts},
};
use hmac::{Hmac, Mac};
use rand::Rng;
use serde::{Deserialize, Serialize};
use sha2::{Digest, Sha256};
use uuid::Uuid;

use crate::{
    App, accounts, chats,
    error::{Error, Result},
    users::User,
};

const MAX_ATTEMPTS: i32 = 5;
const CODES_PER_EMAIL_HOUR: i64 = 5;
const CODES_PER_IP_HOUR: i64 = 30;

/// Quem fez o pedido, a partir do cabeçalho `Authorization: Bearer`.
pub struct Session {
    pub id: Uuid,
    pub user_id: Uuid,
}

impl FromRequestParts<App> for Session {
    type Rejection = Error;

    async fn from_request_parts(parts: &mut Parts, app: &App) -> Result<Self> {
        let token = parts
            .headers
            .get(AUTHORIZATION)
            .and_then(|v| v.to_str().ok())
            .and_then(|v| v.strip_prefix("Bearer "))
            .ok_or(Error::UNAUTHORIZED)?;
        // Sessões sem uso por 90 dias deixam de valer.
        let (id, user_id) = sqlx::query_as::<_, (Uuid, Uuid)>(
            "UPDATE sessions SET last_used_at = now()
             WHERE token_hash = $1 AND last_used_at > now() - interval '90 days'
             RETURNING id, user_id",
        )
        .bind(hash_token(token))
        .fetch_optional(&app.db)
        .await?
        .ok_or(Error::UNAUTHORIZED)?;
        Ok(Self { id, user_id })
    }
}

#[derive(Deserialize)]
pub struct CodeRequest {
    email: String,
}

pub async fn request_code(
    State(app): State<App>,
    ConnectInfo(peer): ConnectInfo<SocketAddr>,
    headers: HeaderMap,
    Json(body): Json<CodeRequest>,
) -> Result<StatusCode> {
    let email = normalize_email(&body.email)?;
    let ip = client_ip(&app, peer, &headers);
    let review = app
        .review
        .as_ref()
        .filter(|(reviewer, _)| *reviewer == email)
        .map(|(_, code)| code.clone());
    let sent_by_mail = review.is_none();
    let code = issue_code(&app, &email, &ip, review).await?;
    if sent_by_mail && let Err(error) = app.mailer.send_code(&email, &code).await {
        tracing::error!("falha ao enviar o código: {error:?}");
        return Err(Error::Client(
            StatusCode::BAD_GATEWAY,
            "mail_failed",
            "Não conseguimos enviar o e-mail. Confira o endereço e tente de novo.",
        ));
    }
    Ok(StatusCode::NO_CONTENT)
}

/// Guarda um código novo para o e-mail, dentro dos limites de pedidos, e o devolve.
pub async fn issue_code(app: &App, email: &str, ip: &str, fixed: Option<String>) -> Result<String> {
    let mut tx = app.db.begin().await?;
    // Pedidos simultâneos para o mesmo e-mail ou IP esperam a vez, senão furariam o limite.
    for key in [email, ip] {
        sqlx::query("SELECT pg_advisory_xact_lock(hashtextextended($1, 0))")
            .bind(key)
            .execute(&mut *tx)
            .await?;
    }
    sqlx::query("DELETE FROM login_requests WHERE created_at < now() - interval '1 hour'")
        .execute(&mut *tx)
        .await?;
    let (by_email, by_ip, recent) = sqlx::query_as::<_, (i64, i64, bool)>(
        "SELECT count(*) FILTER (WHERE email = $1),
                count(*) FILTER (WHERE ip = $2),
                coalesce(bool_or(email = $1 AND created_at > now() - interval '45 seconds'), false)
         FROM login_requests WHERE email = $1 OR ip = $2",
    )
    .bind(email)
    .bind(ip)
    .fetch_one(&mut *tx)
    .await?;
    if recent {
        return Err(Error::too_many(
            "code_recent",
            "Acabamos de enviar um código. Espere um pouco para pedir outro.",
        ));
    }
    if by_email >= CODES_PER_EMAIL_HOUR || by_ip >= CODES_PER_IP_HOUR {
        return Err(Error::too_many(
            "code_limit",
            "Muitos códigos pedidos. Tente de novo em uma hora.",
        ));
    }

    let code = fixed.unwrap_or_else(|| format!("{:06}", rand::rng().random_range(0..1_000_000)));
    sqlx::query("INSERT INTO login_requests (email, ip) VALUES ($1, $2)")
        .bind(email)
        .bind(ip)
        .execute(&mut *tx)
        .await?;
    sqlx::query(
        "INSERT INTO login_codes (email, code_hash, expires_at)
         VALUES ($1, $2, now() + interval '10 minutes')
         ON CONFLICT (email) DO UPDATE
         SET code_hash = excluded.code_hash, expires_at = excluded.expires_at, attempts = 0",
    )
    .bind(email)
    .bind(hash_code(app, email, &code))
    .execute(&mut *tx)
    .await?;
    tx.commit().await?;
    Ok(code)
}

#[derive(Deserialize)]
pub struct VerifyRequest {
    email: String,
    code: String,
    #[serde(default)]
    device: String,
    /// Versão dos termos que a pessoa aceitou.
    terms: Option<String>,
}

#[derive(Serialize)]
pub struct LoginResponse {
    token: String,
    /// Identifica o aparelho nas chaves de criptografia.
    device_id: Uuid,
    user: User,
}

/// Confere o código e o gasta. Devolve o e-mail normalizado.
pub async fn spend_code(app: &App, email: &str, code: &str) -> Result<String> {
    let wrong = || Error::invalid("code_wrong", "Código errado ou vencido.");
    let email = normalize_email(email)?;

    // Conta a tentativa antes de comparar, para valer mesmo com erro.
    let stored = sqlx::query_scalar::<_, String>(
        "UPDATE login_codes SET attempts = attempts + 1
         WHERE email = $1 AND attempts < $2 AND expires_at > now()
         RETURNING code_hash",
    )
    .bind(&email)
    .bind(MAX_ATTEMPTS)
    .fetch_optional(&app.db)
    .await?
    .ok_or_else(wrong)?;
    if !code_matches(app, &email, code.trim(), &stored) {
        return Err(wrong());
    }
    // O código serve uma vez só, mesmo com dois pedidos ao mesmo tempo.
    let used = sqlx::query("DELETE FROM login_codes WHERE email = $1 AND code_hash = $2")
        .bind(&email)
        .bind(&stored)
        .execute(&app.db)
        .await?;
    if used.rows_affected() == 0 {
        return Err(wrong());
    }
    Ok(email)
}

pub async fn verify(
    State(app): State<App>,
    Json(body): Json<VerifyRequest>,
) -> Result<Json<LoginResponse>> {
    let email = spend_code(&app, &body.email, &body.code).await?;
    let mut tx = app.db.begin().await?;
    accounts::check_suspended(&mut tx, &app.secret, &email).await?;
    let terms = body.terms.map(|t| t.chars().take(20).collect::<String>());
    let user = sqlx::query_as::<_, User>(
        "INSERT INTO users (email, terms, terms_at) VALUES ($1, $2, CASE WHEN $2 IS NOT NULL THEN now() END)
         ON CONFLICT (email) DO UPDATE SET terms = coalesce(excluded.terms, users.terms),
             terms_at = coalesce(excluded.terms_at, users.terms_at)
         RETURNING id, username, name",
    )
    .bind(&email)
    .bind(terms)
    .fetch_one(&mut *tx)
    .await?;
    let token = hex::encode(rand::rng().random::<[u8; 32]>());
    let device: String = body.device.chars().take(80).collect();
    // Uma conta fica em um aparelho por vez: entrar aqui encerra a sessão do anterior.
    chats::forget_device(&mut tx, user.id).await?;
    sqlx::query("DELETE FROM sessions WHERE user_id = $1")
        .bind(user.id)
        .execute(&mut *tx)
        .await?;
    let device_id: Uuid = sqlx::query_scalar(
        "INSERT INTO sessions (user_id, token_hash, device) VALUES ($1, $2, $3) RETURNING id",
    )
    .bind(user.id)
    .bind(hash_token(&token))
    .bind(device)
    .fetch_one(&mut *tx)
    .await?;
    tx.commit().await?;
    app.hub.close(user.id, Some(device_id));
    Ok(Json(LoginResponse {
        token,
        device_id,
        user,
    }))
}

pub async fn logout(State(app): State<App>, session: Session) -> Result<StatusCode> {
    let mut tx = app.db.begin().await?;
    chats::forget_device(&mut tx, session.user_id).await?;
    sqlx::query("DELETE FROM sessions WHERE id = $1")
        .bind(session.id)
        .execute(&mut *tx)
        .await?;
    tx.commit().await?;
    app.hub.close(session.user_id, None);
    Ok(StatusCode::NO_CONTENT)
}

pub fn normalize_email(raw: &str) -> Result<String> {
    let email = raw.trim().to_lowercase();
    let valid = email.len() <= 254
        && email.parse::<lettre::Address>().is_ok()
        && email.rsplit('@').next().is_some_and(|d| d.contains('.'));
    if valid {
        Ok(email)
    } else {
        Err(Error::invalid(
            "email_invalid",
            "Confira o e-mail digitado.",
        ))
    }
}

/// O último item do X-Forwarded-For é o que o nosso proxy escreveu; os anteriores o cliente forja.
pub fn client_ip(app: &App, peer: SocketAddr, headers: &HeaderMap) -> String {
    let forwarded = headers
        .get_all("x-forwarded-for")
        .iter()
        .next_back()
        .and_then(|v| v.to_str().ok())
        .and_then(|v| v.rsplit(',').next())
        .map(|v| v.trim().to_owned());
    match forwarded {
        Some(ip) if app.trust_proxy && !ip.is_empty() => ip,
        _ => peer.ip().to_string(),
    }
}

/// O token é aleatório e longo, então um SHA-256 simples basta para guardá-lo.
pub fn hash_token(token: &str) -> String {
    hex::encode(Sha256::digest(token))
}

/// Seis dígitos são fáceis de testar um a um; sem a chave do servidor, o hash vazado não ajuda.
fn code_mac(app: &App, email: &str, code: &str) -> Hmac<Sha256> {
    let mut mac = <Hmac<Sha256> as Mac>::new_from_slice(app.secret.as_bytes())
        .expect("HMAC aceita chave de qualquer tamanho");
    mac.update(email.as_bytes());
    mac.update(b":");
    mac.update(code.as_bytes());
    mac
}

fn hash_code(app: &App, email: &str, code: &str) -> String {
    hex::encode(code_mac(app, email, code).finalize().into_bytes())
}

fn code_matches(app: &App, email: &str, code: &str, stored: &str) -> bool {
    hex::decode(stored).is_ok_and(|bytes| code_mac(app, email, code).verify_slice(&bytes).is_ok())
}
