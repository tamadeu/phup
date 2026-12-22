use axum::{Json, extract::State, http::StatusCode};
use base64::{Engine, engine::general_purpose::STANDARD};
use serde::{Deserialize, Deserializer, Serialize, Serializer, de::Error as _};

use crate::{
    App,
    auth::Session,
    error::{Error, Result},
};

const MAX_PACKAGES: usize = 50;

/// Bytes que viajam em base64 dentro do JSON. O servidor não sabe abri-los.
#[derive(Clone, Debug, sqlx::Type)]
#[sqlx(transparent)]
pub struct Blob(pub Vec<u8>);

impl Serialize for Blob {
    fn serialize<S: Serializer>(&self, serializer: S) -> std::result::Result<S::Ok, S::Error> {
        serializer.serialize_str(&STANDARD.encode(&self.0))
    }
}

impl<'de> Deserialize<'de> for Blob {
    fn deserialize<D: Deserializer<'de>>(deserializer: D) -> std::result::Result<Self, D::Error> {
        let text = String::deserialize(deserializer)?;
        STANDARD.decode(text).map(Self).map_err(D::Error::custom)
    }
}

#[derive(Deserialize)]
pub struct Upload {
    key_packages: Vec<Blob>,
    last_resort: Blob,
}

/// Troca todos os pacotes de chaves do aparelho.
pub async fn replace(
    State(app): State<App>,
    session: Session,
    Json(body): Json<Upload>,
) -> Result<StatusCode> {
    let fits = |blob: &Blob| (1..=4096).contains(&blob.0.len());
    if body.key_packages.len() > MAX_PACKAGES
        || !body.key_packages.iter().all(fits)
        || !fits(&body.last_resort)
    {
        return Err(Error::invalid("keys_invalid", "Chaves inválidas."));
    }
    let mut tx = app.db.begin().await?;
    sqlx::query("DELETE FROM key_packages WHERE session_id = $1")
        .bind(session.id)
        .execute(&mut *tx)
        .await?;
    sqlx::query(
        "INSERT INTO key_packages (session_id, last_resort, data)
         SELECT $1, false, data FROM unnest($2::bytea[]) AS t(data)
         UNION ALL SELECT $1, true, $3",
    )
    .bind(session.id)
    .bind(
        body.key_packages
            .into_iter()
            .map(|b| b.0)
            .collect::<Vec<_>>(),
    )
    .bind(body.last_resort)
    .execute(&mut *tx)
    .await?;
    tx.commit().await?;
    Ok(StatusCode::NO_CONTENT)
}

#[derive(Serialize)]
pub struct Remaining {
    remaining: i64,
}

pub async fn remaining(State(app): State<App>, session: Session) -> Result<Json<Remaining>> {
    let remaining = sqlx::query_scalar(
        "SELECT count(*) FROM key_packages WHERE session_id = $1 AND NOT last_resort",
    )
    .bind(session.id)
    .fetch_one(&app.db)
    .await?;
    Ok(Json(Remaining { remaining }))
}
