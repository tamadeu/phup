//! Busca de GIFs. O Klipy exige que os pedidos saiam direto de cada aparelho, então o servidor
//! só entrega a chave, que assim pode ser trocada sem publicar outra versão do app.

use axum::{Json, extract::State};
use serde::Serialize;

use crate::{
    App,
    auth::Session,
    error::{Error, Result},
};

#[derive(Clone, Serialize)]
pub struct Search {
    pub url: String,
    pub key: String,
}

pub async fn search(State(app): State<App>, _session: Session) -> Result<Json<Search>> {
    app.gifs
        .map(Json)
        .ok_or_else(|| Error::not_found("gifs_off", "A busca de GIFs não está ligada."))
}
