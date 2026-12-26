//! Páginas públicas: política, termos, segurança infantil e exclusão de conta.

use axum::{
    extract::Path,
    http::{HeaderName, header},
    response::{IntoResponse, Response},
};

use crate::{
    error::Error,
    users::{normalize_username, valid_username},
};

type Page<B> = ([(HeaderName, &'static str); 4], B);

fn page<B>(kind: &'static str, body: B) -> Page<B> {
    let headers = [
        (header::CONTENT_TYPE, kind),
        (
            header::CONTENT_SECURITY_POLICY,
            "default-src 'none'; style-src 'self'; script-src 'self'; connect-src 'self'; \
             form-action 'none'; base-uri 'none'; frame-ancestors 'none'",
        ),
        (header::X_CONTENT_TYPE_OPTIONS, "nosniff"),
        (header::REFERRER_POLICY, "no-referrer"),
    ];
    (headers, body)
}

const HTML: &str = "text/html; charset=utf-8";

pub async fn home() -> impl IntoResponse {
    page(HTML, include_str!("../web/inicio.html"))
}
/// Onde o QR code de uma pessoa leva quem o lê com a câmera do celular. Não conta se o usuário existe.
pub async fn person(Path(username): Path<String>) -> Response {
    let username = normalize_username(&username);
    if !valid_username(&username) {
        return Error::not_found("page_not_found", "Este endereço não existe.").into_response();
    }
    let body = include_str!("../web/pessoa.html").replace("{usuario}", &username);
    page(HTML, body).into_response()
}
pub async fn privacy() -> impl IntoResponse {
    page(HTML, include_str!("../web/privacidade.html"))
}
pub async fn terms() -> impl IntoResponse {
    page(HTML, include_str!("../web/termos.html"))
}
pub async fn child_safety() -> impl IntoResponse {
    page(HTML, include_str!("../web/seguranca-infantil.html"))
}
pub async fn delete_account() -> impl IntoResponse {
    page(HTML, include_str!("../web/excluir-conta.html"))
}
pub async fn delete_script() -> impl IntoResponse {
    page(
        "text/javascript; charset=utf-8",
        include_str!("../web/excluir-conta.js"),
    )
}
pub async fn style() -> impl IntoResponse {
    page("text/css; charset=utf-8", include_str!("../web/estilo.css"))
}
