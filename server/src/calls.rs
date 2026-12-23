//! Credenciais temporárias do serviço que liga os aparelhos em uma chamada (TURN).
//!
//! O convite, a resposta e o fim da chamada viajam como mensagens cifradas. O servidor não
//! sabe quem ligou para quem, e o áudio passa pelo TURN já cifrado entre os aparelhos.

use std::time::{Duration, SystemTime, UNIX_EPOCH};

use axum::{Json, extract::State};
use base64::{Engine, engine::general_purpose::STANDARD};
use hmac::{Hmac, Mac};
use serde::Serialize;
use sha1::Sha1;
use sha2::Sha256;
use uuid::Uuid;

use crate::{
    App,
    auth::Session,
    error::{Error, Result},
};

/// Uma chamada não passa disso: o TURN recusa renovar com a credencial vencida.
const LIFETIME: Duration = Duration::from_secs(12 * 60 * 60);

#[derive(Clone)]
pub struct Turn {
    pub host: String,
    /// O mesmo `static-auth-secret` do coturn.
    pub secret: String,
}

#[derive(Serialize)]
pub struct Relay {
    urls: Vec<String>,
    username: String,
    password: String,
    expires_in: u64,
}

impl Turn {
    /// Formato do coturn com `use-auth-secret`: o nome leva a validade, e a senha o assina.
    pub fn relay(&self, user: Uuid, now: SystemTime) -> Result<Relay> {
        let expires = (now + LIFETIME).duration_since(UNIX_EPOCH)?.as_secs();
        let username = format!("{expires}:{}", self.alias(user)?);
        let mut mac = Hmac::<Sha1>::new_from_slice(self.secret.as_bytes())?;
        mac.update(username.as_bytes());
        let host = &self.host;
        Ok(Relay {
            urls: vec![
                format!("stun:{host}:3478"),
                format!("turn:{host}:3478?transport=udp"),
                format!("turn:{host}:3478?transport=tcp"),
            ],
            password: STANDARD.encode(mac.finalize().into_bytes()),
            username,
            expires_in: LIFETIME.as_secs(),
        })
    }

    /// Sempre o mesmo por pessoa, para o limite do coturn valer, mas sem revelar a conta no log.
    fn alias(&self, user: Uuid) -> Result<String> {
        let mut mac = Hmac::<Sha256>::new_from_slice(self.secret.as_bytes())?;
        mac.update(b"apelido");
        mac.update(user.as_bytes());
        Ok(hex::encode(&mac.finalize().into_bytes()[..8]))
    }
}

pub async fn relay(State(app): State<App>, session: Session) -> Result<Json<Relay>> {
    let turn = app
        .turn
        .as_ref()
        .ok_or_else(|| Error::not_found("calls_off", "As chamadas estão desligadas."))?;
    Ok(Json(turn.relay(session.user_id, SystemTime::now())?))
}
