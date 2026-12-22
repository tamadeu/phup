use std::sync::{Arc, Mutex};

use anyhow::Context;
use lettre::{AsyncSmtpTransport, AsyncTransport, Message, Tokio1Executor, message::Mailbox};

use crate::config::MailConfig;

#[derive(Clone)]
pub enum Mailer {
    Smtp {
        transport: AsyncSmtpTransport<Tokio1Executor>,
        from: Mailbox,
    },
    Log,
    /// Usado nos testes: guarda (e-mail, código).
    Memory(Arc<Mutex<Vec<(String, String)>>>),
}

impl Mailer {
    pub fn new(config: MailConfig) -> anyhow::Result<Self> {
        Ok(match config {
            MailConfig::Log => {
                tracing::warn!("PHUP_DEV_LOG_CODES ligado: os códigos de login vão para o log");
                Self::Log
            }
            MailConfig::Smtp { url, from } => Self::Smtp {
                transport: AsyncSmtpTransport::<Tokio1Executor>::from_url(&url)
                    .context("SMTP_URL inválida")?
                    .build(),
                from: from.parse().context("MAIL_FROM inválido")?,
            },
        })
    }

    pub async fn send_code(&self, email: &str, code: &str) -> anyhow::Result<()> {
        match self {
            Self::Log => tracing::info!("código de login de {email}: {code}"),
            Self::Memory(sent) => sent.lock().unwrap().push((email.into(), code.into())),
            Self::Smtp { transport, from } => {
                let message = Message::builder()
                    .from(from.clone())
                    .to(email.parse()?)
                    .subject(format!("{code} é o seu código do Phup"))
                    .body(format!(
                        "Seu código para entrar no Phup é {code}.\n\n\
                         Ele vale por 10 minutos. Não passe para ninguém.\n\
                         Se você não pediu este código, pode ignorar este e-mail.\n"
                    ))?;
                transport.send(message).await?;
            }
        }
        Ok(())
    }
}
