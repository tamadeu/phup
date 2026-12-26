//! Testa a leitura de um documento, sem banco e sem guardar nada:
//!
//! ```sh
//! DIDIT_API_KEY=... cargo run --example documento -- frente.jpg [verso.jpg]
//! ```
//!
//! Mostra só se o documento foi aceito e a data de nascimento, ou os motivos da recusa.

use anyhow::Context;
use phup_server::age::{Reader, URL};

#[tokio::main]
async fn main() -> anyhow::Result<()> {
    let key = std::env::var("DIDIT_API_KEY").context("defina a variável DIDIT_API_KEY")?;
    let mut photos = std::env::args().skip(1).map(std::fs::read);
    let front = photos.next().context("diga o arquivo da frente")??;
    let back = photos.next().transpose()?;
    println!(
        "{:?}",
        Reader::new(URL.into(), key)?.read(front, back).await?
    );
    Ok(())
}
