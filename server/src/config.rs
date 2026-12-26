use anyhow::{Context, bail};

use crate::{age, auth::normalize_email, calls::Turn, gifs::Search, push::ApnsKey};

pub struct Config {
    pub database_url: String,
    pub port: u16,
    /// Chave do HMAC dos códigos de login.
    pub secret: String,
    /// Atrás do Traefik, o IP real vem no X-Forwarded-For.
    pub trust_proxy: bool,
    pub mail: MailConfig,
    /// JSON da conta de serviço do Firebase. Sem ele, não há notificações no Android.
    pub fcm: Option<String>,
    /// Chave da Apple. Sem ela, não há notificações no iPhone.
    pub apns: Option<ApnsKey>,
    /// Serviço que liga os aparelhos nas chamadas.
    pub turn: Option<Turn>,
    /// `email:codigo` da conta de demonstração para a revisão da loja.
    pub review: Option<(String, String)>,
    /// Busca de GIFs no Klipy.
    pub gifs: Option<Search>,
    /// Endereço e chave da Didit, que lê os documentos.
    pub documents: Option<(String, String)>,
    /// Quem entra no painel de administração. Sem ninguém, ele não existe.
    pub admins: Vec<String>,
    /// Onde estão as páginas do painel, já compiladas.
    pub admin_dir: String,
}

pub enum MailConfig {
    Smtp {
        url: String,
        from: String,
        reports: String,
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
                reports: optional("REPORT_EMAIL").unwrap_or("contato@kobbo.com.br".into()),
            }
        };
        let review = optional("REVIEW_LOGIN").map(|v| review(&v)).transpose()?;
        let admins = optional("ADMIN_EMAILS").map_or(Ok(vec![]), |v| admins(&v))?;
        // O código da conta de revisão é fixo e conhecido por outras pessoas.
        if review
            .as_ref()
            .is_some_and(|(email, _)| admins.contains(email))
        {
            bail!("ADMIN_EMAILS: o e-mail de REVIEW_LOGIN não pode administrar");
        }
        Ok(Self {
            documents: optional("DIDIT_API_KEY")
                .map(|key| (optional("DIDIT_URL").unwrap_or(age::URL.into()), key)),
            admins,
            admin_dir: optional("ADMIN_DIR").unwrap_or("/admin".into()),
            database_url: required("DATABASE_URL")?,
            port: std::env::var("PORT")
                .map_or(Ok(8080), |p| p.parse())
                .context("PORT inválida")?,
            secret,
            trust_proxy: flag("TRUST_PROXY"),
            mail,
            fcm: optional("FCM_SERVICE_ACCOUNT"),
            apns: optional("APNS_KEY").map(apns).transpose()?,
            turn: optional("TURN_HOST")
                .zip(optional("TURN_SECRET"))
                .map(|(host, secret)| Turn { host, secret }),
            review,
            gifs: optional("KLIPY_KEY").map(|key| Search {
                url: optional("KLIPY_URL").unwrap_or("https://api.klipy.com/api/v1".into()),
                key,
            }),
        })
    }
}

fn apns(key: String) -> anyhow::Result<ApnsKey> {
    Ok(ApnsKey {
        key,
        key_id: required("APNS_KEY_ID")?,
        team_id: required("APNS_TEAM_ID")?,
        topic: optional("APNS_TOPIC").unwrap_or("br.com.kobbo.phup".into()),
    })
}

fn admins(value: &str) -> anyhow::Result<Vec<String>> {
    value
        .split(',')
        .map(|email| {
            normalize_email(email)
                .map_err(|_| anyhow::anyhow!("ADMIN_EMAILS: {} não é um e-mail", email.trim()))
        })
        .collect()
}

fn review(value: &str) -> anyhow::Result<(String, String)> {
    let (email, code) = value
        .split_once(':')
        .context("REVIEW_LOGIN: use email:codigo")?;
    if code.len() != 6 || !code.bytes().all(|b| b.is_ascii_digit()) {
        bail!("REVIEW_LOGIN: o código precisa de 6 números");
    }
    Ok((email.trim().to_lowercase(), code.to_owned()))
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
