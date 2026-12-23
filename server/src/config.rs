use anyhow::{Context, bail};

use crate::calls::Turn;

pub struct Config {
    pub database_url: String,
    pub port: u16,
    /// Chave do HMAC dos códigos de login.
    pub secret: String,
    /// Atrás do Traefik, o IP real vem no X-Forwarded-For.
    pub trust_proxy: bool,
    pub mail: MailConfig,
    /// JSON da conta de serviço do Firebase. Sem ele, não há notificações.
    pub fcm: Option<String>,
    /// Serviço que liga os aparelhos nas chamadas.
    pub turn: Option<Turn>,
}

pub enum MailConfig {
    Smtp {
        url: String,
        from: String,
    },
    /// Só para desenvolvimento: o código aparece no log.
    Log,
}

impl Config {
    pub fn from_env() -> anyhow::Result<Self> {
        let secret = required("PHUP_SECRET")?;
        if secret.len() < 32 {
            bail!("PHUP_SECRET precisa de pelo menos 32 caracteres (use: openssl rand -hex 32)");
        }
        let mail = if flag("PHUP_DEV_LOG_CODES") {
            MailConfig::Log
        } else {
            MailConfig::Smtp {
                url: required("SMTP_URL")?,
                from: required("MAIL_FROM")?,
            }
        };
        Ok(Self {
            database_url: required("DATABASE_URL")?,
            port: std::env::var("PORT")
                .map_or(Ok(8080), |p| p.parse())
                .context("PORT inválida")?,
            secret,
            trust_proxy: flag("TRUST_PROXY"),
            mail,
            fcm: optional("FCM_SERVICE_ACCOUNT"),
            turn: optional("TURN_HOST")
                .zip(optional("TURN_SECRET"))
                .map(|(host, secret)| Turn { host, secret }),
        })
    }
}

fn required(name: &str) -> anyhow::Result<String> {
    optional(name).with_context(|| format!("defina a variável {name}"))
}

fn optional(name: &str) -> Option<String> {
    std::env::var(name).ok().filter(|v| !v.trim().is_empty())
}

fn flag(name: &str) -> bool {
    std::env::var(name).is_ok_and(|v| v == "true" || v == "1")
}
