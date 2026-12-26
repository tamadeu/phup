use axum::{Json, extract::State};
use serde::{Deserialize, Serialize};
use uuid::Uuid;

use crate::{
    App,
    auth::Session,
    error::{Error, Result},
};

#[derive(Clone, Debug, Serialize, sqlx::FromRow)]
pub struct User {
    pub id: Uuid,
    pub username: Option<String>,
    pub name: Option<String>,
}

pub async fn me(State(app): State<App>, session: Session) -> Result<Json<User>> {
    let user = sqlx::query_as("SELECT id, username, name FROM users WHERE id = $1")
        .bind(session.user_id)
        .fetch_one(&app.db)
        .await?;
    Ok(Json(user))
}

#[derive(Deserialize)]
pub struct Profile {
    name: String,
    username: String,
}

pub async fn update_me(
    State(app): State<App>,
    session: Session,
    Json(body): Json<Profile>,
) -> Result<Json<User>> {
    let name = body.name.trim();
    if name.is_empty() || name.chars().count() > 50 || name.chars().any(char::is_control) {
        return Err(Error::invalid(
            "name_invalid",
            "Escreva um nome de até 50 letras.",
        ));
    }
    let username = normalize_username(&body.username);
    if !valid_username(&username) {
        return Err(Error::invalid(
            "username_invalid",
            "Use de 3 a 20 letras sem acento, números ou _, começando por letra.",
        ));
    }

    let updated = sqlx::query_as::<_, User>(
        "UPDATE users SET name = $2, username = $3 WHERE id = $1 RETURNING id, username, name",
    )
    .bind(session.user_id)
    .bind(name)
    .bind(username)
    .fetch_one(&app.db)
    .await;
    match updated {
        Ok(user) => Ok(Json(user)),
        Err(sqlx::Error::Database(e)) if e.is_unique_violation() => Err(Error::conflict(
            "username_taken",
            "Esse nome de usuário já está em uso.",
        )),
        Err(e) => Err(e.into()),
    }
}

pub fn valid_username(username: &str) -> bool {
    (3..=20).contains(&username.len())
        && username.starts_with(|c: char| c.is_ascii_lowercase())
        && username
            .chars()
            .all(|c| c.is_ascii_lowercase() || c.is_ascii_digit() || c == '_')
}

pub fn normalize_username(raw: &str) -> String {
    raw.trim().trim_start_matches('@').to_lowercase()
}
