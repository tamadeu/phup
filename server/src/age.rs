//! Idade, lida de um documento pela Didit.
//!
//! As fotos só passam por aqui a caminho da leitura: não são gravadas nem vão para o log, e a
//! Didit recebe o pedido de não guardá-las. Da resposta, fica só a data de nascimento.

use std::time::Duration;

use anyhow::{Context, anyhow, bail};
use axum::{Json, extract::State, http::StatusCode};
use reqwest::multipart::{Form, Part};
use serde::Deserialize;
use sqlx::{PgConnection, PgPool};
use uuid::Uuid;

use crate::{
    App,
    auth::Session,
    error::{Error, Result},
    hub::Event,
    keys::Blob,
};

pub const URL: &str = "https://verification.didit.me";
/// Uma foto de celular reduzida fica bem abaixo disso.
const MAX_IMAGE: usize = 5 * 1024 * 1024;
/// As duas fotos em base64, com folga.
pub const MAX_BODY: usize = 14 * 1024 * 1024;
const CHECKS_PER_DAY: i64 = 5;
/// Idade mínima dos termos de uso.
const MIN_YEARS: i32 = 13;

#[derive(Clone)]
pub struct Reader {
    http: reqwest::Client,
    url: String,
    key: String,
}

/// O que interessa do documento. Nome, número e fotos são descartados.
#[derive(Debug, PartialEq)]
pub enum Reading {
    /// Data de nascimento, no formato AAAA-MM-DD.
    Accepted(String),
    /// Os motivos, com os códigos da Didit.
    Refused(Vec<String>),
}

#[derive(Deserialize)]
struct Answer {
    id_verification: Document,
}

#[derive(Deserialize)]
struct Document {
    status: String,
    date_of_birth: Option<String>,
    first_name: Option<String>,
    last_name: Option<String>,
    full_name: Option<String>,
    #[serde(default)]
    warnings: Vec<Warning>,
}

#[derive(Deserialize)]
struct Warning {
    risk: String,
    log_type: Option<String>,
}

impl Reader {
    pub fn new(url: String, key: String) -> anyhow::Result<Self> {
        Ok(Self {
            http: reqwest::Client::builder()
                .timeout(Duration::from_secs(60))
                .build()?,
            url,
            key,
        })
    }

    pub async fn read(&self, front: Vec<u8>, back: Option<Vec<u8>>) -> anyhow::Result<Reading> {
        let mut form = Form::new()
            // Sem isto, a Didit guarda as fotos.
            .text("save_api_request", "false")
            .text("perform_document_liveness", "true")
            .part("front_image", image(front)?);
        if let Some(back) = back {
            form = form.part("back_image", image(back)?);
        }
        let response = self
            .http
            .post(format!("{}/v3/id-verification/", self.url))
            .header("x-api-key", &self.key)
            .multipart(form)
            .send()
            .await?;
        let status = response.status();
        if status == StatusCode::BAD_REQUEST {
            // O corpo do erro só tem o motivo, sem dados do documento.
            let text = response.text().await?;
            if text.contains("COULD_NOT_RECOGNIZE_DOCUMENT") {
                return Ok(Reading::Refused(vec![
                    "COULD_NOT_RECOGNIZE_DOCUMENT".into(),
                ]));
            }
            bail!("a Didit recusou o pedido: {text}");
        }
        if !status.is_success() {
            bail!("a Didit respondeu {status}: confira a chave e o crédito");
        }
        let document = response
            .json::<Answer>()
            .await
            .context("resposta inesperada da Didit")?
            .id_verification;
        // No sandbox, qualquer foto é aprovada como um adulto fictício.
        if [
            &document.first_name,
            &document.last_name,
            &document.full_name,
        ]
        .into_iter()
        .flatten()
        .any(|name| name.to_lowercase().contains("sandbox"))
        {
            bail!("DIDIT_API_KEY é do sandbox, que aprova qualquer documento: use a de produção");
        }
        if document.status != "Approved" {
            let reasons = document
                .warnings
                .into_iter()
                .filter(|w| w.log_type.as_deref().is_none_or(|kind| kind == "error"))
                .map(|w| w.risk);
            return Ok(Reading::Refused(reasons.collect()));
        }
        let birth = document
            .date_of_birth
            .filter(|date| is_date(date))
            .ok_or_else(|| anyhow!("documento aprovado sem data de nascimento"))?;
        Ok(Reading::Accepted(birth))
    }
}

fn is_date(text: &str) -> bool {
    text.len() == 10
        && text.bytes().enumerate().all(|(i, b)| match i {
            4 | 7 => b == b'-',
            _ => b.is_ascii_digit(),
        })
}

fn kind(data: &[u8]) -> Option<(&'static str, &'static str)> {
    if data.starts_with(b"\xFF\xD8\xFF") {
        Some(("image/jpeg", "documento.jpg"))
    } else if data.starts_with(b"\x89PNG\r\n\x1a\n") {
        Some(("image/png", "documento.png"))
    } else {
        None
    }
}

fn image(data: Vec<u8>) -> anyhow::Result<Part> {
    let (mime, name) = kind(&data).context("a foto precisa ser JPEG ou PNG")?;
    Ok(Part::bytes(data).file_name(name).mime_str(mime)?)
}

fn refusal(reasons: &[String]) -> Error {
    let has = |codes: &[&str]| reasons.iter().any(|r| codes.contains(&r.as_str()));
    if has(&["DOCUMENT_EXPIRED"]) {
        Error::invalid(
            "document_expired",
            "Este documento está vencido. Envie outro que esteja válido.",
        )
    } else if has(&[
        "SCREEN_CAPTURE_DETECTED",
        "PRINTED_COPY_DETECTED",
        "PUBLIC_DOCUMENT_IMAGE_DETECTED",
    ]) {
        Error::invalid(
            "document_not_original",
            "Fotografe o documento original, não uma tela, cópia ou impressão.",
        )
    } else if has(&[
        "COULD_NOT_RECOGNIZE_DOCUMENT",
        "NAME_NOT_DETECTED",
        "DATE_OF_BIRTH_NOT_DETECTED",
        "DOCUMENT_NUMBER_NOT_DETECTED",
        "CRITICAL_FIELD_OCCLUSION_DETECTED",
    ]) {
        Error::invalid(
            "document_unreadable",
            "Não conseguimos ler o documento. Tire outra foto, com boa luz e os quatro cantos aparecendo.",
        )
    } else {
        Error::invalid(
            "document_refused",
            "Não conseguimos confirmar este documento. Tente outra foto ou outro documento.",
        )
    }
}

#[derive(Deserialize)]
pub struct Photos {
    front: Blob,
    back: Option<Blob>,
}

pub async fn check(
    State(app): State<App>,
    session: Session,
    Json(body): Json<Photos>,
) -> Result<StatusCode> {
    let reader = app.documents.as_ref().ok_or_else(|| {
        Error::not_found("documents_off", "A leitura de documentos não está ligada.")
    })?;
    if [Some(&body.front), body.back.as_ref()]
        .into_iter()
        .flatten()
        .any(|photo| photo.0.len() > MAX_IMAGE || kind(&photo.0).is_none())
    {
        return Err(Error::invalid(
            "document_invalid",
            "Envie fotos em JPEG ou PNG, de até 5 MB.",
        ));
    }
    let attempt = start(&app, session.user_id).await?;
    let reading = match reader.read(body.front.0, body.back.map(|b| b.0)).await {
        Ok(reading) => reading,
        Err(error) => {
            // A falha não é da pessoa, então não conta como tentativa.
            sqlx::query("DELETE FROM document_checks WHERE id = $1")
                .bind(attempt)
                .execute(&app.db)
                .await?;
            tracing::error!("falha ao ler um documento: {error:?}");
            return Err(Error::Client(
                StatusCode::BAD_GATEWAY,
                "documents_failed",
                "Não conseguimos ler o documento agora. Tente de novo em alguns minutos.",
            ));
        }
    };
    let birth = match reading {
        Reading::Accepted(birth) => birth,
        Reading::Refused(reasons) => return Err(refusal(&reasons)),
    };
    let saved = sqlx::query(
        "UPDATE users SET birth_date = $2::text::date, birth_checked_at = now()
         WHERE id = $1 AND birth_date IS NULL
           AND $2::text::date <= current_date - make_interval(years => $3)",
    )
    .bind(session.user_id)
    .bind(birth)
    .bind(MIN_YEARS)
    .execute(&app.db)
    .await?
    .rows_affected();
    if saved == 0 {
        return Err(Error::conflict(
            "too_young",
            "O Phup é para quem tem 13 anos ou mais.",
        ));
    }
    app.hub.send(session.user_id, &Event::Guardian);
    Ok(StatusCode::NO_CONTENT)
}

/// Registra a tentativa antes de ler, para o limite valer com pedidos simultâneos.
async fn start(app: &App, user: Uuid) -> Result<Uuid> {
    let mut tx = app.db.begin().await?;
    let verified: bool = sqlx::query_scalar(
        "SELECT birth_date IS NOT NULL FROM users WHERE id = $1 FOR NO KEY UPDATE",
    )
    .bind(user)
    .fetch_one(&mut *tx)
    .await?;
    if verified {
        return Err(Error::conflict(
            "already_verified",
            "Sua idade já foi confirmada.",
        ));
    }
    let recent: i64 = sqlx::query_scalar(
        "SELECT count(*) FROM document_checks
         WHERE user_id = $1 AND created_at > now() - interval '1 day'",
    )
    .bind(user)
    .fetch_one(&mut *tx)
    .await?;
    if recent >= CHECKS_PER_DAY {
        return Err(Error::too_many(
            "documents_limit",
            "Muitas tentativas hoje. Tente de novo amanhã.",
        ));
    }
    let id = sqlx::query_scalar("INSERT INTO document_checks (user_id) VALUES ($1) RETURNING id")
        .bind(user)
        .fetch_one(&mut *tx)
        .await?;
    tx.commit().await?;
    Ok(id)
}

/// Correção feita pela equipe, quando a leitura errou. Sem data, a pessoa pode mandar outro
/// documento, já com novas tentativas. Devolve quem perdeu o guardião.
pub async fn correct(db: &mut PgConnection, user: Uuid, birth: Option<&str>) -> Result<Vec<Uuid>> {
    let invalid = || Error::invalid("birth_invalid", "Essa data não existe.");
    if birth.is_some_and(|date| !is_date(date)) {
        return Err(invalid());
    }
    let adult: bool = match birth {
        None => false,
        Some(date) => {
            let (allowed, adult): (bool, bool) = sqlx::query_as(
                "SELECT d <= current_date - make_interval(years => $2)
                            AND d > current_date - interval '120 years',
                        d <= current_date - interval '18 years'
                 FROM (SELECT $1::text::date AS d) birth",
            )
            .bind(date)
            .bind(MIN_YEARS)
            .fetch_one(&mut *db)
            .await
            .map_err(|error| match error {
                sqlx::Error::Database(_) => invalid(), // como 30 de fevereiro
                other => other.into(),
            })?;
            if !allowed {
                return Err(Error::invalid(
                    "birth_out_of_range",
                    "O Phup é para quem tem 13 anos ou mais. Confira a data.",
                ));
            }
            adult
        }
    };
    sqlx::query(
        "UPDATE users SET birth_date = $2::text::date,
             birth_checked_at = CASE WHEN $2 IS NOT NULL THEN now() END WHERE id = $1",
    )
    .bind(user)
    .bind(birth)
    .execute(&mut *db)
    .await?;
    sqlx::query("DELETE FROM document_checks WHERE user_id = $1")
        .bind(user)
        .execute(&mut *db)
        .await?;
    if adult {
        return Ok(vec![]);
    }
    // Só um adulto confirmado pode seguir como guardião.
    Ok(sqlx::query_scalar(
        "UPDATE users SET guardian_id = NULL, guardian_since = NULL
         WHERE guardian_id = $1 RETURNING id",
    )
    .bind(user)
    .fetch_all(db)
    .await?)
}

/// As tentativas só servem para o limite do dia.
pub async fn delete_expired(db: &PgPool) -> sqlx::Result<u64> {
    let result =
        sqlx::query("DELETE FROM document_checks WHERE created_at < now() - interval '1 day'")
            .execute(db)
            .await?;
    Ok(result.rows_affected())
}
