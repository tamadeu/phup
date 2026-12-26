//! Acorda o aparelho pelo Firebase Cloud Messaging.
//!
//! O aviso não leva texto, nome nem conversa: o app busca o envelope cifrado aqui e o abre
//! no próprio aparelho. O Google fica sabendo só que chegou algo, e quando.

use std::{
    sync::{Arc, Mutex},
    time::{Duration, Instant, SystemTime, UNIX_EPOCH},
};

use anyhow::{Context, bail};
use axum::{Json, extract::State, http::StatusCode};
use base64::{Engine, engine::general_purpose::STANDARD};
use jsonwebtoken::{Algorithm, EncodingKey, Header};
use serde::Deserialize;
use serde_json::json;
use uuid::Uuid;

use crate::{
    App,
    auth::Session,
    error::{Error, Result},
};

const FCM: &str = "https://fcm.googleapis.com";
const SCOPE: &str = "https://www.googleapis.com/auth/firebase.messaging";

#[derive(Clone)]
pub enum Pusher {
    Off,
    Fcm(Arc<Fcm>),
    /// Usado nos testes: guarda os endereços avisados.
    Memory(Arc<Mutex<Vec<String>>>),
}

#[derive(Debug, PartialEq)]
pub enum Outcome {
    Sent,
    /// O app foi desinstalado ou trocou de endereço.
    Gone,
}

#[derive(Deserialize)]
struct Account {
    project_id: String,
    client_email: String,
    private_key: String,
    token_uri: String,
}

pub struct Fcm {
    http: reqwest::Client,
    base: String,
    account: Account,
    key: EncodingKey,
    access: tokio::sync::Mutex<Option<(String, Instant)>>,
}

#[derive(Deserialize)]
struct Access {
    access_token: String,
    expires_in: u64,
}

impl Fcm {
    pub fn new(account: &str) -> anyhow::Result<Self> {
        Self::with_base(account, FCM)
    }

    pub fn with_base(account: &str, base: &str) -> anyhow::Result<Self> {
        // Em base64, o JSON atravessa painéis e arquivos .env sem se estragar.
        let decoded = STANDARD.decode(account.trim()).ok();
        let account = match &decoded {
            Some(bytes) => std::str::from_utf8(bytes).unwrap_or_default(),
            None => account,
        };
        // O erro não pode citar o conteúdo, que é secreto e iria para o log.
        let account: Account = serde_json::from_str(account).map_err(|_| {
            anyhow::anyhow!("FCM_SERVICE_ACCOUNT não é uma conta de serviço do Firebase")
        })?;
        let key = EncodingKey::from_rsa_pem(account.private_key.as_bytes())
            .map_err(|_| anyhow::anyhow!("a private_key de FCM_SERVICE_ACCOUNT é inválida"))?;
        Ok(Self {
            http: reqwest::Client::builder()
                .timeout(Duration::from_secs(15))
                .build()?,
            base: base.into(),
            account,
            key,
            access: Default::default(),
        })
    }

    async fn access_token(&self) -> anyhow::Result<String> {
        let mut cached = self.access.lock().await;
        if let Some((token, expires)) = &*cached
            && *expires > Instant::now()
        {
            return Ok(token.clone());
        }
        let now = SystemTime::now().duration_since(UNIX_EPOCH)?.as_secs();
        let claims = json!({
            "iss": self.account.client_email,
            "scope": SCOPE,
            "aud": self.account.token_uri,
            "iat": now,
            "exp": now + 3600,
        });
        let assertion = jsonwebtoken::encode(&Header::new(Algorithm::RS256), &claims, &self.key)?;
        let access: Access = self
            .http
            .post(&self.account.token_uri)
            .form(&[
                ("grant_type", "urn:ietf:params:oauth:grant-type:jwt-bearer"),
                ("assertion", &assertion),
            ])
            .send()
            .await?
            .error_for_status()
            .context("o Google recusou a conta de serviço")?
            .json()
            .await?;
        let expires = Instant::now() + Duration::from_secs(access.expires_in.saturating_sub(60));
        *cached = Some((access.access_token.clone(), expires));
        Ok(access.access_token)
    }

    async fn wake(&self, token: &str) -> anyhow::Result<Outcome> {
        let url = format!(
            "{}/v1/projects/{}/messages:send",
            self.base, self.account.project_id
        );
        let body = json!({ "message": {
            "token": token,
            "data": { "type": "wake" },
            "android": { "priority": "HIGH" },
        }});
        let response = self
            .http
            .post(url)
            .bearer_auth(self.access_token().await?)
            .json(&body)
            .send()
            .await?;
        match response.status().as_u16() {
            200 => Ok(Outcome::Sent),
            404 => Ok(Outcome::Gone),
            status => {
                if status == 401 {
                    *self.access.lock().await = None;
                }
                bail!(
                    "o Firebase respondeu {status}: {}",
                    response.text().await.unwrap_or_default()
                )
            }
        }
    }
}

impl Pusher {
    pub async fn wake(&self, token: &str) -> anyhow::Result<Outcome> {
        match self {
            Self::Off => Ok(Outcome::Sent),
            Self::Fcm(fcm) => fcm.wake(token).await,
            Self::Memory(sent) => {
                sent.lock().unwrap().push(token.into());
                Ok(Outcome::Sent)
            }
        }
    }
}

#[derive(Deserialize)]
pub struct Registration {
    token: String,
}

pub async fn register(
    State(app): State<App>,
    session: Session,
    Json(body): Json<Registration>,
) -> Result<StatusCode> {
    if !(1..=4096).contains(&body.token.len()) || !body.token.is_ascii() {
        return Err(Error::invalid("push_invalid", "Endereço inválido."));
    }
    let mut tx = app.db.begin().await?;
    // Se outra conta usava este mesmo aparelho, os avisos dela não vêm mais para cá.
    sqlx::query("UPDATE sessions SET push_token = NULL WHERE push_token = $1 AND id <> $2")
        .bind(&body.token)
        .bind(session.id)
        .execute(&mut *tx)
        .await?;
    sqlx::query("UPDATE sessions SET push_token = $1 WHERE id = $2")
        .bind(&body.token)
        .bind(session.id)
        .execute(&mut *tx)
        .await?;
    tx.commit().await?;
    Ok(StatusCode::NO_CONTENT)
}

/// Avisa em segundo plano, se o envelope ainda não chegou ao aparelho.
pub fn notify(app: &App, user: Uuid, envelope: i64) {
    if matches!(app.pusher, Pusher::Off) {
        return;
    }
    let app = app.clone();
    tokio::spawn(async move {
        // Uma conexão aberta pode estar morta sem o servidor saber: dá um tempo para o recibo.
        if app.hub.is_online(user) {
            tokio::time::sleep(app.push_grace).await;
        }
        if let Err(error) = wake_user(&app, user, envelope).await {
            tracing::warn!("falha ao avisar um aparelho: {error:?}");
        }
    });
}

async fn wake_user(app: &App, user: Uuid, envelope: i64) -> anyhow::Result<()> {
    let token: Option<String> = sqlx::query_scalar(
        "SELECT s.push_token FROM envelopes e
         JOIN chat_members m ON m.chat_id = e.chat_id AND m.user_id = $1
         JOIN sessions s ON s.user_id = m.user_id
         WHERE e.id = $2 AND s.push_token IS NOT NULL
           AND greatest(m.delivered_id, m.skipped_id) < e.id",
    )
    .bind(user)
    .bind(envelope)
    .fetch_optional(&app.db)
    .await?;
    match token {
        Some(token) => wake_device(app, &token).await,
        None => Ok(()),
    }
}

async fn wake_device(app: &App, token: &str) -> anyhow::Result<()> {
    if app.pusher.wake(token).await? == Outcome::Gone {
        sqlx::query("UPDATE sessions SET push_token = NULL WHERE push_token = $1")
            .bind(token)
            .execute(&app.db)
            .await?;
    }
    Ok(())
}

/// Avisa em segundo plano que há um pedido a aprovar. Com o app aberto, ele ignora este aviso.
pub fn notify_guardian(app: &App, user: Uuid) {
    if matches!(app.pusher, Pusher::Off) {
        return;
    }
    let app = app.clone();
    tokio::spawn(async move {
        if let Err(error) = wake_guardian(&app, user).await {
            tracing::warn!("falha ao avisar um guardião: {error:?}");
        }
    });
}

async fn wake_guardian(app: &App, user: Uuid) -> anyhow::Result<()> {
    let token: Option<String> = sqlx::query_scalar(
        "SELECT push_token FROM sessions WHERE user_id = $1 AND push_token IS NOT NULL",
    )
    .bind(user)
    .fetch_optional(&app.db)
    .await?;
    match token {
        Some(token) => wake_device(app, &token).await,
        None => Ok(()),
    }
}
