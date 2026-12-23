use axum::{
    Json,
    http::StatusCode,
    response::{IntoResponse, Response},
};
use serde_json::json;

pub type Result<T> = std::result::Result<T, Error>;

/// Erro que chega ao app: um código estável e um texto pronto para mostrar.
#[derive(Debug)]
pub enum Error {
    Client(StatusCode, &'static str, &'static str),
    Internal(anyhow::Error),
}

impl Error {
    pub const UNAUTHORIZED: Self = Self::Client(
        StatusCode::UNAUTHORIZED,
        "unauthorized",
        "Sua sessão terminou. Entre de novo.",
    );

    pub fn invalid(code: &'static str, message: &'static str) -> Self {
        Self::Client(StatusCode::UNPROCESSABLE_ENTITY, code, message)
    }

    pub fn not_found(code: &'static str, message: &'static str) -> Self {
        Self::Client(StatusCode::NOT_FOUND, code, message)
    }

    pub fn conflict(code: &'static str, message: &'static str) -> Self {
        Self::Client(StatusCode::CONFLICT, code, message)
    }

    pub fn too_many(code: &'static str, message: &'static str) -> Self {
        Self::Client(StatusCode::TOO_MANY_REQUESTS, code, message)
    }
}

impl Error {
    /// O que o app recebe. Uma falha interna vai para o log, sem detalhes na resposta.
    pub fn describe(self) -> (StatusCode, &'static str, &'static str) {
        match self {
            Self::Client(status, code, message) => (status, code, message),
            Self::Internal(error) => {
                tracing::error!("{error:?}");
                (
                    StatusCode::INTERNAL_SERVER_ERROR,
                    "internal",
                    "Algo deu errado aqui. Tente de novo.",
                )
            }
        }
    }
}

impl IntoResponse for Error {
    fn into_response(self) -> Response {
        let (status, code, message) = self.describe();
        (status, Json(json!({ "code": code, "message": message }))).into_response()
    }
}

impl<E: Into<anyhow::Error>> From<E> for Error {
    fn from(error: E) -> Self {
        Self::Internal(error.into())
    }
}
