//! Páginas públicas: política, termos, segurança infantil e exclusão de conta.

use axum::{
    http::{HeaderName, header},
    response::IntoResponse,
};

type Page = ([(HeaderName, &'static str); 4], &'static str);

fn page(kind: &'static str, body: &'static str) -> Page {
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
