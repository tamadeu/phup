use std::{
    net::SocketAddr,
    sync::{Arc, Mutex},
    time::Duration,
};

use base64::Engine;
use futures_util::{SinkExt, StreamExt};
use phup_server::{
    App, accounts, age, backup,
    calls::Turn,
    files,
    hub::Hub,
    mail::Mailer,
    moments, positions,
    push::{Apns, ApnsKey, Fcm, Outcome, Pusher},
    router,
};
use reqwest::{Method, StatusCode};
use serde_json::{Value, json};
use sqlx::PgPool;
use tokio_tungstenite::{
    connect_async,
    tungstenite::{Message as Frame, client::IntoClientRequest},
};
use uuid::Uuid;

struct Server {
    host: String,
    http: reqwest::Client,
    mails: Arc<Mutex<Vec<(String, String)>>>,
    pushes: Arc<Mutex<Vec<String>>>,
}

struct Person {
    id: String,
    token: String,
}

impl Server {
    async fn start(db: PgPool) -> Self {
        let mails = Arc::default();
        let pushes = Arc::default();
        let app = App {
            db,
            mailer: Mailer::Memory(Arc::clone(&mails)),
            hub: Hub::default(),
            pusher: Pusher::Memory(Arc::clone(&pushes)),
            push_grace: Duration::from_millis(300),
            secret: "segredo-de-teste".into(),
            turn: Some(Turn {
                host: "turn.exemplo.com".into(),
                secret: "segredo".into(),
            }),
            gifs: Some(phup_server::gifs::Search {
                url: "https://exemplo.com".into(),
                key: "chave".into(),
            }),
            review: Some(("revisor@exemplo.com".into(), "246810".into())),
            documents: Some(age::Reader::new(didit().await, "chave-didit".into()).unwrap()),
            trust_proxy: false,
            admins: ["chefe@exemplo.com".to_owned()].into(),
            panel: Arc::default(),
            started: std::time::Instant::now(),
        };
        let listener = tokio::net::TcpListener::bind("127.0.0.1:0").await.unwrap();
        let host = listener.local_addr().unwrap().to_string();
        let service = router(app).into_make_service_with_connect_info::<SocketAddr>();
        tokio::spawn(async move { axum::serve(listener, service).await.unwrap() });
        let http = reqwest::Client::builder().no_proxy().build().unwrap();
        Self {
            host,
            http,
            mails,
            pushes,
        }
    }

    async fn call(
        &self,
        method: Method,
        path: &str,
        token: &str,
        body: Value,
    ) -> (StatusCode, Value) {
        let mut request = self
            .http
            .request(method.clone(), format!("http://{}/v1{path}", self.host))
            .bearer_auth(token);
        if method != Method::GET {
            request = request.json(&body);
        }
        let response = request.send().await.unwrap();
        let status = response.status();
        let text = response.text().await.unwrap();
        (status, serde_json::from_str(&text).unwrap_or(Value::Null))
    }

    async fn get(&self, path: &str, token: &str) -> Value {
        let (status, body) = self.call(Method::GET, path, token, Value::Null).await;
        assert_eq!(status, 200, "{body}");
        body
    }

    async fn post(&self, path: &str, token: &str, body: Value) -> (StatusCode, Value) {
        self.call(Method::POST, path, token, body).await
    }

    async fn code_for(&self, email: &str) -> String {
        let (status, body) = self.post("/auth/code", "", json!({ "email": email })).await;
        assert_eq!(status, 204, "{body}");
        self.mails.lock().unwrap().last().unwrap().1.clone()
    }

    async fn person(&self, username: &str) -> Person {
        let email = format!("{username}@exemplo.com");
        let code = self.code_for(&email).await;
        let (status, body) = self
            .post("/auth/verify", "", json!({ "email": email, "code": code }))
            .await;
        assert_eq!(status, 200, "{body}");
        assert_eq!(body["user"]["username"], Value::Null);
        let token = body["token"].as_str().unwrap().to_owned();
        let profile = json!({ "name": username.to_uppercase(), "username": username });
        let (status, body) = self.call(Method::PUT, "/me", &token, profile).await;
        assert_eq!(status, 200, "{body}");
        Person {
            id: body["id"].as_str().unwrap().to_owned(),
            token,
        }
    }

    async fn chat(&self, from: &Person, username: &str) -> String {
        let (status, body) = self
            .post("/chats", &from.token, json!({ "username": username }))
            .await;
        assert_eq!(status, 200, "{body}");
        body["id"].as_str().unwrap().to_owned()
    }

    /// Publica chaves de mentira: para o servidor, são só bytes.
    async fn publish(&self, person: &Person, packages: &[&str]) {
        let body = json!({
            "key_packages": packages.iter().map(|p| b64(p)).collect::<Vec<_>>(),
            "last_resort": b64("reserva"),
        });
        let (status, body) = self.call(Method::PUT, "/keys", &person.token, body).await;
        assert_eq!(status, 204, "{body}");
    }

    async fn open(&self, from: &Person, chat: &str, generation: i32) -> (StatusCode, Value) {
        let body = json!({ "client_id": Uuid::new_v4(), "generation": generation, "welcome": b64("convite") });
        self.post(&format!("/chats/{chat}/group"), &from.token, body)
            .await
    }

    async fn say(&self, from: &Person, chat: &str, generation: i32, text: &str) -> Value {
        let body = message(generation, text);
        let (status, body) = self
            .post(&format!("/chats/{chat}/messages"), &from.token, body)
            .await;
        assert_eq!(status, 200, "{body}");
        body
    }

    async fn socket(&self, person: &Person) -> Socket {
        let mut request = format!("ws://{}/v1/ws", self.host)
            .into_client_request()
            .unwrap();
        let bearer = format!("Bearer {}", person.token).parse().unwrap();
        request.headers_mut().insert("authorization", bearer);
        Socket(connect_async(request).await.unwrap().0)
    }
}

struct Socket(
    tokio_tungstenite::WebSocketStream<tokio_tungstenite::MaybeTlsStream<tokio::net::TcpStream>>,
);

impl Socket {
    async fn next(&mut self) -> Option<Value> {
        let read = async {
            loop {
                match self.0.next().await? {
                    Ok(Frame::Text(text)) => return serde_json::from_str(&text).ok(),
                    Ok(Frame::Close(_)) | Err(_) => return None,
                    Ok(_) => {}
                }
            }
        };
        tokio::time::timeout(Duration::from_secs(5), read)
            .await
            .expect("nenhum evento em 5 segundos")
    }
}

#[sqlx::test]
async fn codigo_vale_uma_vez_e_trava_apos_cinco_erros(db: PgPool) {
    let server = Server::start(db).await;
    let try_code = async |email: &str, code: &str| {
        let body = json!({ "email": email, "code": code });
        server.post("/auth/verify", "", body).await.0
    };

    let code = server.code_for(" Ana@Exemplo.com ").await;
    assert_eq!(code.len(), 6);
    assert_eq!(try_code("ana@exemplo.com", &code).await, 200);
    assert_eq!(try_code("ana@exemplo.com", &code).await, 422);

    let code = server.code_for("beto@exemplo.com").await;
    let wrong = if code == "000000" { "111111" } else { "000000" };
    for _ in 0..5 {
        assert_eq!(try_code("beto@exemplo.com", wrong).await, 422);
    }
    assert_eq!(try_code("beto@exemplo.com", &code).await, 422);
}

#[sqlx::test]
async fn limita_pedidos_de_codigo(db: PgPool) {
    let server = Server::start(db.clone()).await;
    let ask = async || {
        let body = json!({ "email": "ana@exemplo.com" });
        let (status, body) = server.post("/auth/code", "", body).await;
        (
            status.as_u16(),
            body["code"].as_str().unwrap_or("").to_owned(),
        )
    };
    let wait = async || {
        sqlx::query("UPDATE login_requests SET created_at = created_at - interval '1 minute'")
            .execute(&db)
            .await
            .unwrap();
    };

    assert_eq!(ask().await.0, 204);
    assert_eq!(ask().await, (429, "code_recent".into()));
    for _ in 0..4 {
        wait().await;
        assert_eq!(ask().await.0, 204);
    }
    wait().await;
    assert_eq!(ask().await, (429, "code_limit".into()));
}

#[sqlx::test]
async fn valida_email_e_perfil(db: PgPool) {
    let server = Server::start(db).await;
    for email in ["", "ana", "ana@local", "a b@c.com"] {
        let (status, _) = server
            .post("/auth/code", "", json!({ "email": email }))
            .await;
        assert_eq!(status, 422, "{email}");
    }
    let ana = server.person("ana").await;
    server.person("beto").await;
    let put = async |name: &str, username: &str| {
        let body = json!({ "name": name, "username": username });
        server.call(Method::PUT, "/me", &ana.token, body).await
    };
    assert_eq!(put("Ana", "beto").await.1["code"], "username_taken");
    assert_eq!(put("Ana", "an").await.1["code"], "username_invalid");
    assert_eq!(put("Ana", "ána_").await.1["code"], "username_invalid");
    assert_eq!(put("  ", "ana").await.1["code"], "name_invalid");
    assert_eq!(put("Ana Souza", "@Ana_1").await.1["username"], "ana_1");
}

fn b64(text: &str) -> String {
    base64::engine::general_purpose::STANDARD.encode(text)
}

fn message(generation: i32, text: &str) -> Value {
    json!({ "client_id": Uuid::new_v4(), "generation": generation, "payload": b64(text) })
}

async fn stored(db: &PgPool) -> i64 {
    sqlx::query_scalar("SELECT count(*) FROM envelopes")
        .fetch_one(db)
        .await
        .unwrap()
}

#[sqlx::test]
async fn conversa_em_tempo_real_e_apaga_o_que_chegou(db: PgPool) {
    let server = Server::start(db.clone()).await;
    let (ana, beto) = (server.person("ana").await, server.person("beto").await);
    let (mut ana_ws, mut beto_ws) = (server.socket(&ana).await, server.socket(&beto).await);
    let chat = server.chat(&ana, "@Beto").await;
    assert_eq!(server.chat(&beto, "ana").await, chat);

    let typing = json!({ "type": "typing", "chat_id": chat }).to_string();
    ana_ws.0.send(Frame::text(typing)).await.unwrap();
    let typing = beto_ws.next().await.unwrap();
    assert_eq!(
        (&typing["type"], &typing["user_id"]),
        (&json!("typing"), &json!(ana.id))
    );

    assert_eq!(server.open(&ana, &chat, 1).await.0, 204);
    let sent = server.say(&ana, &chat, 1, "cifrado").await;
    let invite = beto_ws.next().await.unwrap()["envelope"].clone();
    assert_eq!(
        (&invite["kind"], &invite["generation"]),
        (&json!("welcome"), &json!(1))
    );
    let received = beto_ws.next().await.unwrap()["envelope"].clone();
    assert_eq!(
        (&received["id"], &received["payload"]),
        (&sent["id"], &json!(b64("cifrado")))
    );
    assert_eq!(received["sender_id"], ana.id);

    let path = format!("/chats/{chat}/messages");
    assert_eq!(
        server.get(&path, &beto.token).await,
        json!([invite, received])
    );
    assert_eq!(server.get(&path, &ana.token).await, json!([]));
    assert_eq!(stored(&db).await, 2);

    // O recibo não passa do último envelope, mesmo com um id absurdo.
    let body = json!({ "message_id": 999_999, "read": true });
    let receipt = format!("/chats/{chat}/receipt");
    assert_eq!(server.post(&receipt, &beto.token, body).await.0, 204);
    let event = ana_ws.next().await.unwrap();
    assert_eq!(
        (&event["read_id"], &event["delivered_id"]),
        (&sent["id"], &sent["id"])
    );
    assert_eq!(
        server.get("/chats", &ana.token).await[0]["peer_read_id"],
        sent["id"]
    );
    assert_eq!(stored(&db).await, 0);
}

#[sqlx::test]
async fn reenviar_nao_duplica(db: PgPool) {
    let server = Server::start(db.clone()).await;
    let (ana, beto) = (server.person("ana").await, server.person("beto").await);
    let chat = server.chat(&ana, "beto").await;
    server.open(&ana, &chat, 1).await;
    let path = format!("/chats/{chat}/messages");
    let body = message(1, "oi");

    let first = server.post(&path, &ana.token, body.clone()).await;
    let second = server.post(&path, &ana.token, body.clone()).await;
    assert_eq!(first, second);
    assert_eq!(server.post(&path, &beto.token, body).await.0, 409);
    assert_eq!(stored(&db).await, 2);
}

#[sqlx::test]
async fn so_uma_pessoa_abre_cada_geracao(db: PgPool) {
    let server = Server::start(db).await;
    let (ana, beto) = (server.person("ana").await, server.person("beto").await);
    let chat = server.chat(&ana, "beto").await;
    let messages = format!("/chats/{chat}/messages");

    let early = server.post(&messages, &ana.token, message(0, "x")).await;
    assert_eq!(early.1["code"], "group_stale");
    let body = json!({ "client_id": Uuid::new_v4(), "generation": 1, "welcome": b64("c") });
    let group = format!("/chats/{chat}/group");
    assert_eq!(server.post(&group, &ana.token, body.clone()).await.0, 204);
    assert_eq!(server.post(&group, &ana.token, body).await.0, 204);
    assert_eq!(server.open(&beto, &chat, 1).await.1["code"], "group_taken");
    assert_eq!(server.open(&beto, &chat, 2).await.0, 204);
    let stale = server.post(&messages, &ana.token, message(1, "x")).await;
    assert_eq!(stale.1["code"], "group_stale");
    server.say(&ana, &chat, 2, "x").await;
}

#[sqlx::test]
async fn cada_pacote_de_chaves_sai_uma_vez(db: PgPool) {
    let server = Server::start(db).await;
    let (ana, beto) = (server.person("ana").await, server.person("beto").await);
    let chat = server.chat(&ana, "beto").await;
    let claim = async || {
        let path = format!("/chats/{chat}/claim");
        server.post(&path, &ana.token, json!({})).await.1
    };
    assert_eq!(claim().await["code"], "peer_without_device");
    server.publish(&beto, &["um", "dois"]).await;
    assert_eq!(server.get("/keys", &beto.token).await["remaining"], 2);
    for expected in ["um", "dois", "reserva", "reserva"] {
        let claimed = claim().await;
        assert_eq!(claimed["key_package"], b64(expected));
        assert_eq!(claimed["generation"], 1);
    }
    assert_eq!(server.get("/keys", &beto.token).await["remaining"], 0);
}

#[sqlx::test]
async fn trocar_de_aparelho_encerra_o_anterior(db: PgPool) {
    let server = Server::start(db.clone()).await;
    let (ana, beto) = (server.person("ana").await, server.person("beto").await);
    let mut old_socket = server.socket(&beto).await;
    server.publish(&beto, &["antigo"]).await;
    let chat = server.chat(&ana, "beto").await;
    server.open(&ana, &chat, 1).await;
    server.say(&ana, &chat, 1, "para o antigo").await;
    server.say(&beto, &chat, 1, "do antigo").await;
    for _ in 0..2 {
        assert_eq!(old_socket.next().await.unwrap()["type"], "envelope");
    }
    sqlx::query("DELETE FROM login_requests")
        .execute(&db)
        .await
        .unwrap();

    let code = server.code_for("beto@exemplo.com").await;
    let body = json!({ "email": "beto@exemplo.com", "code": code });
    let (_, login) = server.post("/auth/verify", "", body).await;
    assert_eq!(login["user"]["username"], "beto");
    let token = login["token"].as_str().unwrap();

    assert_eq!(old_socket.next().await, None);
    let (status, _) = server
        .call(Method::GET, "/me", &beto.token, Value::Null)
        .await;
    assert_eq!(status, 401);
    // O que esperava pelo aparelho antigo some; o que ele mandou continua na fila da Ana.
    let path = format!("/chats/{chat}/messages");
    assert_eq!(server.get(&path, token).await, json!([]));
    assert_eq!(
        server.get(&path, &ana.token).await[0]["payload"],
        b64("do antigo")
    );
    let listed = server.get("/chats", token).await;
    assert_eq!(
        (&listed[0]["generation"], &listed[0]["ready"]),
        (&json!(2), &json!(false))
    );
    let claim = format!("/chats/{chat}/claim");
    let (_, claimed) = server.post(&claim, &ana.token, json!({})).await;
    assert_eq!(claimed["code"], "peer_without_device");
}

#[sqlx::test]
async fn entrega_a_fila_em_paginas(db: PgPool) {
    let server = Server::start(db).await;
    let (ana, beto) = (server.person("ana").await, server.person("beto").await);
    let chat = server.chat(&ana, "beto").await;
    server.open(&ana, &chat, 1).await;
    for n in 1..=60 {
        server.say(&ana, &chat, 1, &n.to_string()).await;
    }
    let path = format!("/chats/{chat}/messages");
    let first = server.get(&path, &beto.token).await;
    let first = first.as_array().unwrap();
    assert_eq!(first.len(), 50);
    let rest = server
        .get(&format!("{path}?after={}", first[49]["id"]), &beto.token)
        .await;
    assert_eq!(rest.as_array().unwrap().len(), 11);
    assert_eq!(rest[10]["payload"], b64("60"));
}

#[sqlx::test]
async fn estranhos_nao_entram_na_conversa(db: PgPool) {
    let server = Server::start(db).await;
    let (ana, _, eva) = (
        server.person("ana").await,
        server.person("beto").await,
        server.person("eva").await,
    );
    let chat = server.chat(&ana, "beto").await;
    server.open(&ana, &chat, 1).await;
    let messages = format!("/chats/{chat}/messages");
    let (status, _) = server
        .call(Method::GET, &messages, &eva.token, Value::Null)
        .await;
    assert_eq!(status, 404);
    assert_eq!(
        server.post(&messages, &eva.token, message(1, "x")).await.0,
        404
    );
    assert_eq!(server.open(&eva, &chat, 2).await.0, 404);
    let claim = format!("/chats/{chat}/claim");
    assert_eq!(server.post(&claim, &eva.token, json!({})).await.0, 404);
    let body = json!({ "message_id": 1, "read": true });
    let receipt = format!("/chats/{chat}/receipt");
    assert_eq!(server.post(&receipt, &eva.token, body).await.0, 404);
    assert_eq!(server.get("/chats", &eva.token).await, json!([]));
    let own = server
        .post("/chats", &ana.token, json!({ "username": "ana" }))
        .await;
    assert_eq!(own.1["code"], "user_is_you");
}

#[sqlx::test]
async fn sair_encerra_a_sessao_e_o_socket(db: PgPool) {
    let server = Server::start(db).await;
    let ana = server.person("ana").await;
    let mut socket = server.socket(&ana).await;

    assert_eq!(
        server.post("/auth/logout", &ana.token, json!({})).await.0,
        204
    );

    assert_eq!(socket.next().await, None);
    let (status, _) = server
        .call(Method::GET, "/me", &ana.token, Value::Null)
        .await;
    assert_eq!(status, 401);
}

#[sqlx::test]
async fn avisa_so_quem_nao_recebeu(db: PgPool) {
    let server = Server::start(db.clone()).await;
    let (ana, beto) = (server.person("ana").await, server.person("beto").await);
    let chat = server.chat(&ana, "beto").await;
    let register = async |person: &Person, token: &str| {
        let body = json!({ "token": token });
        let (status, _) = server.call(Method::PUT, "/push", &person.token, body).await;
        assert_eq!(status, 204);
    };
    let pushed = async || {
        tokio::time::sleep(Duration::from_millis(600)).await;
        std::mem::take(&mut *server.pushes.lock().unwrap())
    };
    register(&beto, "celular-do-beto").await;

    // O convite sozinho não vira notificação; a mensagem, sim.
    server.open(&ana, &chat, 1).await;
    assert!(pushed().await.is_empty());
    let mut quiet = message(1, "foto nova");
    quiet["silent"] = json!(true);
    let path = format!("/chats/{chat}/messages");
    assert_eq!(server.post(&path, &ana.token, quiet).await.0, 200);
    assert!(pushed().await.is_empty());
    server.say(&ana, &chat, 1, "oi").await;
    assert_eq!(pushed().await, ["celular-do-beto"]);

    // Conectado e confirmando: não precisa de aviso. Conectado e mudo: precisa.
    let mut socket = server.socket(&beto).await;
    let sent = server.say(&ana, &chat, 1, "de novo").await;
    socket.next().await.unwrap();
    let body = json!({ "message_id": sent["id"], "read": false });
    let receipt = format!("/chats/{chat}/receipt");
    server.post(&receipt, &beto.token, body).await;
    assert!(pushed().await.is_empty());
    server.say(&ana, &chat, 1, "alguém aí?").await;
    assert_eq!(pushed().await, ["celular-do-beto"]);

    // O mesmo aparelho passa para outra conta: a anterior para de avisar.
    drop(socket);
    let eva = server.person("eva").await;
    register(&eva, "celular-do-beto").await;
    server.say(&ana, &chat, 1, "sumiu").await;
    assert!(pushed().await.is_empty());

    // Um iPhone diz que o endereço é da Apple. Só vale o que cabe no caminho do pedido.
    let iphone = async |token: &str| {
        let body = json!({ "token": token, "service": "apns" });
        server.call(Method::PUT, "/push", &beto.token, body).await.0
    };
    assert_eq!(iphone("../a1").await, 422);
    assert_eq!(iphone("A1B2").await, 204);
    server.say(&ana, &chat, 1, "no iPhone").await;
    assert_eq!(pushed().await, ["apns:a1b2"]);
}

#[tokio::test]
async fn fala_com_o_firebase() {
    use axum::{Json, Router, extract::Form, http::HeaderMap, routing::post};

    let openssl = std::process::Command::new("openssl")
        .args([
            "genpkey",
            "-algorithm",
            "RSA",
            "-pkeyopt",
            "rsa_keygen_bits:2048",
        ])
        .output()
        .unwrap();
    let logins = Arc::new(Mutex::new(0));
    let count = Arc::clone(&logins);
    let google = Router::new()
        .route(
            "/token",
            post(async move |Form(form): Form<Vec<(String, String)>>| {
                *count.lock().unwrap() += 1;
                assert_eq!(form[1].0, "assertion");
                assert_eq!(form[1].1.split('.').count(), 3);
                Json(json!({ "access_token": "acesso", "expires_in": 3600 }))
            }),
        )
        .route(
            "/v1/projects/phup-teste/messages:send",
            post(async |headers: HeaderMap, Json(body): Json<Value>| {
                assert_eq!(headers["authorization"], "Bearer acesso");
                // Nada além do pedido para acordar pode ir para o Google.
                assert_eq!(body["message"]["data"], json!({ "type": "wake" }));
                assert_eq!(body["message"].as_object().unwrap().len(), 3);
                match body["message"]["token"].as_str().unwrap() {
                    "bom" => axum::http::StatusCode::OK,
                    "sumiu" => axum::http::StatusCode::NOT_FOUND,
                    _ => axum::http::StatusCode::BAD_REQUEST,
                }
            }),
        );
    let listener = tokio::net::TcpListener::bind("127.0.0.1:0").await.unwrap();
    let base = format!("http://{}", listener.local_addr().unwrap());
    tokio::spawn(async move { axum::serve(listener, google).await.unwrap() });

    let account = json!({
        "project_id": "phup-teste",
        "client_email": "phup@exemplo.com",
        "private_key": String::from_utf8(openssl.stdout).unwrap(),
        "token_uri": format!("{base}/token"),
    });
    let fcm = Fcm::with_base(&b64(&account.to_string()), &base).unwrap();
    let pusher = Pusher::new(Some(fcm), None);
    assert_eq!(pusher.wake("bom").await.unwrap(), Outcome::Sent);
    assert_eq!(pusher.wake("sumiu").await.unwrap(), Outcome::Gone);
    assert!(pusher.wake("ruim").await.is_err());
    assert_eq!(*logins.lock().unwrap(), 1);

    let error = Fcm::new(r#"{"private_key":"SEGREDO"}"#).err().unwrap();
    assert!(!format!("{error:?}").contains("SEGREDO"));
}

#[tokio::test]
async fn fala_com_a_apple() {
    use axum::{Json, Router, extract::Path, http::HeaderMap, routing::post};

    let openssl = std::process::Command::new("openssl")
        .args([
            "genpkey",
            "-algorithm",
            "EC",
            "-pkeyopt",
            "ec_paramgen_curve:P-256",
        ])
        .output()
        .unwrap();
    let accesses = Arc::new(Mutex::new(Vec::new()));
    let seen = Arc::clone(&accesses);
    let apple = Router::new().route(
        "/3/device/{token}",
        post(
            async move |Path(token): Path<String>, headers: HeaderMap, Json(body): Json<Value>| {
                let access = headers["authorization"].to_str().unwrap().to_owned();
                let header = access["Bearer ".len()..].split('.').next().unwrap();
                let header = base64::engine::general_purpose::URL_SAFE_NO_PAD
                    .decode(header)
                    .unwrap();
                let header: Value = serde_json::from_slice(&header).unwrap();
                assert_eq!(
                    (&header["alg"], &header["kid"]),
                    (&json!("ES256"), &json!("CHAVE"))
                );
                seen.lock().unwrap().push(access);
                assert_eq!(headers["apns-topic"], "br.com.kobbo.phup");
                assert_eq!(headers["apns-push-type"], "alert");
                // Nada que diga quem escreveu ou o quê pode ir para a Apple.
                let aps = json!({
                    "alert": { "title": "Phup", "body": "Nova mensagem" },
                    "sound": "default",
                    "mutable-content": 1,
                });
                assert_eq!(body, json!({ "aps": aps }));
                match token.as_str() {
                    "a1" => (StatusCode::OK, Json(json!({}))),
                    "a2" => (StatusCode::GONE, Json(json!({ "reason": "Unregistered" }))),
                    "a3" => (
                        StatusCode::BAD_REQUEST,
                        Json(json!({ "reason": "BadDeviceToken" })),
                    ),
                    _ => (
                        StatusCode::FORBIDDEN,
                        Json(json!({ "reason": "ExpiredProviderToken" })),
                    ),
                }
            },
        ),
    );
    let listener = tokio::net::TcpListener::bind("127.0.0.1:0").await.unwrap();
    let base = format!("http://{}", listener.local_addr().unwrap());
    tokio::spawn(async move { axum::serve(listener, apple).await.unwrap() });

    let key = |key: String| ApnsKey {
        key,
        key_id: "CHAVE".into(),
        team_id: "EQUIPE".into(),
        topic: "br.com.kobbo.phup".into(),
    };
    let pem = String::from_utf8(openssl.stdout).unwrap();
    let apns = Apns::with_base(key(b64(&pem)), &base).unwrap();
    let pusher = Pusher::new(None, Some(apns));
    assert_eq!(pusher.wake("apns:a1").await.unwrap(), Outcome::Sent);
    assert_eq!(pusher.wake("apns:a2").await.unwrap(), Outcome::Gone);
    assert_eq!(pusher.wake("apns:a3").await.unwrap(), Outcome::Gone);
    assert!(pusher.wake("apns:a4").await.is_err());
    // Um Android, sem o Firebase ligado: não há a quem avisar.
    assert_eq!(pusher.wake("celular").await.unwrap(), Outcome::Sent);
    {
        // O mesmo acesso serve para todos os pedidos.
        let accesses = accesses.lock().unwrap();
        assert_eq!(accesses.len(), 4);
        assert!(accesses.iter().all(|access| *access == accesses[0]));
    }

    let error = Apns::new(key("SEGREDO".into())).err().unwrap();
    assert!(!format!("{error:?}").contains("SEGREDO"));
}

#[sqlx::test]
async fn arquivos_ficam_ate_serem_baixados(db: PgPool) {
    let server = Server::start(db.clone()).await;
    let (ana, beto, eva) = (
        server.person("ana").await,
        server.person("beto").await,
        server.person("eva").await,
    );
    let chat = server.chat(&ana, "beto").await;
    let other = server.chat(&eva, "beto").await;
    let request = async |method: Method, person: &Person, chat: &str, id: Uuid, body: Vec<u8>| {
        let url = format!("http://{}/v1/chats/{chat}/files/{id}", server.host);
        let response = server
            .http
            .request(method, url)
            .bearer_auth(&person.token)
            .body(body)
            .send()
            .await
            .unwrap();
        (
            response.status().as_u16(),
            response.bytes().await.unwrap().to_vec(),
        )
    };
    let (put, get, delete) = (Method::PUT, Method::GET, Method::DELETE);
    let id = Uuid::new_v4();
    let data = vec![7; files::MAX_FILE];

    assert_eq!(
        request(put.clone(), &ana, &chat, id, data.clone()).await.0,
        204
    );
    // Repetir não troca o conteúdo, e o id não serve para mais ninguém.
    assert_eq!(request(put.clone(), &ana, &chat, id, vec![1]).await.0, 204);
    assert_eq!(request(put.clone(), &eva, &other, id, vec![1]).await.0, 409);
    assert_eq!(
        request(put.clone(), &eva, &chat, Uuid::new_v4(), vec![1])
            .await
            .0,
        404
    );
    assert_eq!(request(get.clone(), &eva, &chat, id, vec![]).await.0, 404);
    assert_eq!(request(get.clone(), &eva, &other, id, vec![]).await.0, 404);
    assert_eq!(
        request(delete.clone(), &eva, &other, id, vec![]).await.0,
        204
    );

    assert_eq!(
        request(get.clone(), &beto, &chat, id, vec![]).await,
        (200, data.clone())
    );
    assert_eq!(request(delete, &beto, &chat, id, vec![]).await.0, 204);
    assert_eq!(request(get.clone(), &beto, &chat, id, vec![]).await.0, 404);

    let big = vec![7; files::MAX_FILE + 1];
    assert_eq!(
        request(put.clone(), &ana, &chat, Uuid::new_v4(), big)
            .await
            .0,
        413
    );
    assert_eq!(
        request(put.clone(), &ana, &chat, Uuid::new_v4(), vec![])
            .await
            .0,
        422
    );
    sqlx::query("INSERT INTO files SELECT gen_random_uuid(), $1::uuid, $2::uuid, 499 * 1024 * 1024, ''::bytea, now() - interval '31 days'")
        .bind(&chat)
        .bind(&ana.id)
        .execute(&db)
        .await
        .unwrap();
    assert_eq!(
        request(put.clone(), &ana, &chat, Uuid::new_v4(), data.clone())
            .await
            .0,
        429
    );
    assert_eq!(files::delete_expired(&db).await.unwrap(), 1);
    assert_eq!(request(put, &ana, &chat, Uuid::new_v4(), data).await.0, 204);
}

impl Server {
    /// Grupo criado pela primeira pessoa, com as demais dentro.
    async fn group(&self, admin: &Person, usernames: &[&str]) -> String {
        let id = Uuid::new_v4().to_string();
        let body = json!({ "usernames": usernames });
        let (status, body) = self
            .call(Method::PUT, &format!("/groups/{id}"), &admin.token, body)
            .await;
        assert_eq!(status, 200, "{body}");
        assert_eq!(body["id"], id);
        id
    }

    async fn queue(&self, person: &Person, chat: &str) -> Vec<String> {
        let path = format!("/chats/{chat}/messages");
        let queue = self.get(&path, &person.token).await;
        let decode = |e: &Value| {
            let bytes = base64::engine::general_purpose::STANDARD
                .decode(e["payload"].as_str().unwrap())
                .unwrap();
            String::from_utf8(bytes).unwrap()
        };
        queue.as_array().unwrap().iter().map(decode).collect()
    }

    async fn ack(&self, person: &Person, chat: &str, id: &Value, read: bool) {
        let body = json!({ "message_id": id, "read": read });
        let path = format!("/chats/{chat}/receipt");
        assert_eq!(self.post(&path, &person.token, body).await.0, 204);
    }

    async fn relogin(&self, db: &PgPool, username: &str) -> String {
        sqlx::query("DELETE FROM login_requests")
            .execute(db)
            .await
            .unwrap();
        let email = format!("{username}@exemplo.com");
        let code = self.code_for(&email).await;
        let body = json!({ "email": email, "code": code });
        let (_, login) = self.post("/auth/verify", "", body).await;
        login["token"].as_str().unwrap().to_owned()
    }
}

#[sqlx::test]
async fn grupo_entrega_a_todos_e_so_entao_apaga(db: PgPool) {
    let server = Server::start(db.clone()).await;
    let (ana, beto, caio) = (
        server.person("ana").await,
        server.person("beto").await,
        server.person("caio").await,
    );
    let mut caio_ws = server.socket(&caio).await;
    let mut ana_ws = server.socket(&ana).await;
    let chat = server.group(&ana, &["beto", "@Caio", "ana"]).await;
    assert_eq!(caio_ws.next().await.unwrap()["type"], "members");
    for person in [&ana, &beto, &caio] {
        // Quem usa uma versão antiga do app não recebe grupos na lista.
        assert_eq!(server.get("/chats", &person.token).await, json!([]));
        let listed = server.get("/chats?groups=true", &person.token).await;
        assert_eq!(listed[0]["group"], true);
        assert_eq!(listed[0]["members"].as_array().unwrap().len(), 3);
        assert_eq!(listed[0]["members"][0]["admin"], true);
        assert_eq!(listed[0].get("peer"), None);
    }

    let claim = format!("/chats/{chat}/claim");
    server.publish(&beto, &["do beto"]).await;
    // O Caio está sem chaves e fica de fora, sem travar o grupo.
    let (_, claimed) = server.post(&claim, &ana.token, json!({})).await;
    assert_eq!(
        claimed["members"],
        json!([{ "user_id": beto.id, "key_package": b64("do beto") }])
    );
    server.publish(&caio, &["do caio"]).await;
    let (_, claimed) = server.post(&claim, &ana.token, json!({})).await;
    assert_eq!(claimed["members"].as_array().unwrap().len(), 2);

    server.open(&ana, &chat, 1).await;
    let sent = server.say(&ana, &chat, 1, "oi, gente").await;
    for kind in ["welcome", "message"] {
        assert_eq!(caio_ws.next().await.unwrap()["envelope"]["kind"], kind);
    }
    for person in [&beto, &caio] {
        assert_eq!(server.queue(person, &chat).await, ["convite", "oi, gente"]);
    }

    // A confirmação só chega a quem enviou quando todos confirmam.
    server.ack(&beto, &chat, &sent["id"], true).await;
    assert_eq!(stored(&db).await, 2);
    server.ack(&caio, &chat, &sent["id"], false).await;
    let event = ana_ws.next().await.unwrap();
    assert_eq!(event["delivered_id"], sent["id"]);
    assert_ne!(event["read_id"], sent["id"]);
    assert_eq!(stored(&db).await, 0);
    server.ack(&caio, &chat, &sent["id"], true).await;
    assert_eq!(ana_ws.next().await.unwrap()["read_id"], sent["id"]);
}

#[sqlx::test]
async fn so_quem_administra_mexe_no_grupo(db: PgPool) {
    let server = Server::start(db.clone()).await;
    let (ana, beto, caio, eva) = (
        server.person("ana").await,
        server.person("beto").await,
        server.person("caio").await,
        server.person("eva").await,
    );
    let chat = server.group(&ana, &["beto"]).await;
    let members = format!("/groups/{chat}/members");
    let add = async |by: &Person, who: &str| {
        let body = json!({ "usernames": [who] });
        server.post(&members, &by.token, body).await
    };
    let remove = async |by: &Person, who: &Person| {
        let path = format!("{members}/{}", who.id);
        server
            .call(Method::DELETE, &path, &by.token, Value::Null)
            .await
            .0
    };
    assert_eq!(add(&beto, "caio").await.1["code"], "not_admin");
    assert_eq!(remove(&beto, &ana).await, 403);
    assert_eq!(add(&eva, "eva").await.0, 404);
    assert_eq!(remove(&eva, &beto).await, 404);
    assert_eq!(add(&ana, "ninguem").await.1["code"], "user_not_found");
    let repeat = json!({ "usernames": ["eva"] });
    let path = format!("/groups/{chat}");
    let taken = server.call(Method::PUT, &path, &eva.token, repeat).await;
    assert_eq!(taken.0, 404);

    server.open(&ana, &chat, 1).await;
    server.say(&ana, &chat, 1, "antes do caio").await;
    let (_, changed) = add(&ana, "caio").await;
    assert_eq!(
        (&changed["generation"], &changed["ready"]),
        (&json!(2), &json!(false))
    );
    // Quem chega não vê a fila anterior, e as chaves antigas deixam de valer.
    assert_eq!(server.queue(&caio, &chat).await, [""; 0]);
    let messages = format!("/chats/{chat}/messages");
    let stale = server.post(&messages, &ana.token, message(1, "x")).await;
    assert_eq!(stale.1["code"], "group_stale");
    server.open(&beto, &chat, 3).await;
    server.say(&beto, &chat, 3, "bem-vindo").await;
    assert_eq!(server.queue(&caio, &chat).await, ["convite", "bem-vindo"]);

    // Quem sai perde o acesso na hora, e o grupo que alguém montava com ele é recusado.
    assert_eq!(remove(&ana, &caio).await, 204);
    assert_eq!(remove(&ana, &caio).await, 404);
    let late = server.open(&beto, &chat, 4).await;
    assert_eq!(late.1["code"], "group_taken");
    let denied = server.call(Method::GET, &messages, &caio.token, Value::Null);
    assert_eq!(denied.await.0, 404);
    let denied = server.post(&messages, &caio.token, message(4, "x")).await;
    assert_eq!(denied.0, 404);
    assert_eq!(
        server.get("/chats?groups=true", &caio.token).await,
        json!([])
    );

    // A única administradora sai: o Beto assume. Ele sai: o grupo acaba.
    assert_eq!(remove(&ana, &ana).await, 204);
    assert_eq!(add(&beto, "caio").await.0, 200);
    let promote = format!("{members}/{}/admin", caio.id);
    let promoted = server.call(Method::PUT, &promote, &beto.token, Value::Null);
    assert_eq!(promoted.await.0, 204);
    assert_eq!(remove(&caio, &beto).await, 204);
    assert_eq!(remove(&caio, &caio).await, 204);
    let left: i64 = sqlx::query_scalar("SELECT count(*) FROM chats")
        .fetch_one(&db)
        .await
        .unwrap();
    assert_eq!(left, 0);
}

#[sqlx::test]
async fn conversa_a_dois_nao_vira_grupo(db: PgPool) {
    let server = Server::start(db).await;
    let (ana, _, eva) = (
        server.person("ana").await,
        server.person("beto").await,
        server.person("eva").await,
    );
    let chat = server.chat(&ana, "beto").await;
    let body = json!({ "usernames": ["eva"] });
    let path = format!("/groups/{chat}/members");
    assert_eq!(server.post(&path, &ana.token, body).await.0, 404);
    let leave = format!("{path}/{}", ana.id);
    let left = server.call(Method::DELETE, &leave, &ana.token, Value::Null);
    assert_eq!(left.await.0, 404);
    assert_eq!(
        server.get("/chats?groups=true", &eva.token).await,
        json!([])
    );
}

#[sqlx::test]
async fn aparelho_novo_no_grupo_recebe_o_reenvio(db: PgPool) {
    let server = Server::start(db.clone()).await;
    let (ana, beto, caio) = (
        server.person("ana").await,
        server.person("beto").await,
        server.person("caio").await,
    );
    let chat = server.group(&ana, &["beto", "caio"]).await;
    server.open(&ana, &chat, 1).await;
    let path = format!("/chats/{chat}/messages");
    let mut body = message(1, "original");
    let (_, first) = server.post(&path, &ana.token, body.clone()).await;
    server.ack(&beto, &chat, &first["id"], false).await;

    let caio = Person {
        token: server.relogin(&db, "caio").await,
        ..caio
    };
    assert_eq!(server.queue(&caio, &chat).await, [""; 0]);
    let listed = server.get("/chats?groups=true", &ana.token).await;
    let members = listed[0]["members"].as_array().unwrap();
    let member = members.iter().find(|m| m["id"] == caio.id).unwrap();
    assert_eq!(member["skipped_id"], first["id"]);
    assert_eq!(member["delivered_id"], 0);

    // Mesma mensagem, cifrada para o grupo novo: vale como outra na fila.
    server.open(&ana, &chat, 3).await;
    body["generation"] = json!(3);
    body["payload"] = json!(b64("reenvio"));
    let (_, second) = server.post(&path, &ana.token, body.clone()).await;
    assert!(second["id"].as_i64() > first["id"].as_i64());
    assert_eq!(server.post(&path, &ana.token, body).await.1, second);
    assert_eq!(server.queue(&caio, &chat).await, ["convite", "reenvio"]);
}

#[sqlx::test]
async fn arquivo_do_grupo_espera_todos(db: PgPool) {
    let server = Server::start(db).await;
    let (ana, beto, caio) = (
        server.person("ana").await,
        server.person("beto").await,
        server.person("caio").await,
    );
    let chat = server.group(&ana, &["beto", "caio"]).await;
    let url = |id: Uuid| format!("http://{}/v1/chats/{chat}/files/{id}", server.host);
    let ask = async |method: Method, person: &Person, id: Uuid| {
        let request = server.http.request(method, url(id));
        let request = request.bearer_auth(&person.token).body(vec![1]);
        request.send().await.unwrap().status().as_u16()
    };
    let (one, two) = (Uuid::new_v4(), Uuid::new_v4());
    for id in [one, two] {
        assert_eq!(ask(Method::PUT, &ana, id).await, 204);
        assert_eq!(ask(Method::DELETE, &beto, id).await, 204);
        assert_eq!(ask(Method::GET, &caio, id).await, 200);
    }
    assert_eq!(ask(Method::DELETE, &caio, one).await, 204);
    assert_eq!(ask(Method::GET, &caio, one).await, 404);
    // Quem falta sai do grupo: o arquivo não tem mais por que esperar.
    let path = format!("/groups/{chat}/members/{}", caio.id);
    server
        .call(Method::DELETE, &path, &ana.token, Value::Null)
        .await;
    assert_eq!(ask(Method::GET, &beto, two).await, 404);
}

#[sqlx::test]
async fn backup_e_de_cada_pessoa_e_sobrevive_a_troca_de_aparelho(db: PgPool) {
    let server = Server::start(db.clone()).await;
    let (ana, beto) = (server.person("ana").await, server.person("beto").await);
    let ask = async |method: Method, token: &str, body: Vec<u8>| {
        let url = format!("http://{}/v1/backup", server.host);
        let request = server.http.request(method, url).bearer_auth(token);
        let response = request.body(body).send().await.unwrap();
        let status = response.status().as_u16();
        (status, response.bytes().await.unwrap().to_vec())
    };
    assert_eq!(ask(Method::GET, &ana.token, vec![]).await.0, 404);
    assert_eq!(ask(Method::PUT, &ana.token, vec![]).await.0, 422);
    assert_eq!(ask(Method::PUT, "errado", vec![1]).await.0, 401);
    let full = vec![7; backup::MAX_BACKUP];
    assert_eq!(ask(Method::PUT, &ana.token, full).await.0, 200);
    assert_eq!(ask(Method::PUT, &ana.token, b"novo".into()).await.0, 200);
    let big = vec![7; backup::MAX_BACKUP + 1];
    assert_eq!(ask(Method::PUT, &ana.token, big).await.0, 413);
    assert_eq!(ask(Method::GET, &beto.token, vec![]).await.0, 404);
    assert_eq!(ask(Method::DELETE, &beto.token, vec![]).await.0, 204);

    let token = server.relogin(&db, "ana").await;
    assert_eq!(ask(Method::GET, &ana.token, vec![]).await.0, 401);
    assert_eq!(server.get("/backup/info", &token).await["size"], 4);
    assert_eq!(
        ask(Method::GET, &token, vec![]).await,
        (200, b"novo".into())
    );
    assert_eq!(ask(Method::DELETE, &token, vec![]).await.0, 204);
    assert_eq!(ask(Method::GET, &token, vec![]).await.0, 404);
}

#[sqlx::test]
async fn momentos_somem_em_um_dia(db: PgPool) {
    let server = Server::start(db.clone()).await;
    let (ana, beto) = (server.person("ana").await, server.person("beto").await);
    let ask = async |method: Method, token: &str, id: Uuid, body: Vec<u8>| {
        let url = format!("http://{}/v1/moments/{id}", server.host);
        let request = server.http.request(method, url).bearer_auth(token);
        let response = request.body(body).send().await.unwrap();
        let status = response.status().as_u16();
        (status, response.bytes().await.unwrap().to_vec())
    };
    let id = Uuid::new_v4();
    assert_eq!(ask(Method::PUT, &ana.token, id, vec![]).await.0, 422);
    assert_eq!(ask(Method::PUT, &ana.token, id, vec![1, 2]).await.0, 204);
    assert_eq!(ask(Method::PUT, &ana.token, id, vec![9]).await.0, 204);
    assert_eq!(ask(Method::PUT, &beto.token, id, vec![9]).await.0, 409);
    assert_eq!(ask(Method::GET, "ninguem", id, vec![]).await.0, 401);
    assert_eq!(ask(Method::DELETE, &beto.token, id, vec![]).await.0, 204);
    let got = ask(Method::GET, &beto.token, id, vec![]).await;
    assert_eq!(got, (200, vec![1, 2]));

    for _ in 1..30 {
        let id = Uuid::new_v4();
        assert_eq!(ask(Method::PUT, &ana.token, id, vec![1]).await.0, 204);
    }
    let extra = Uuid::new_v4();
    assert_eq!(ask(Method::PUT, &ana.token, extra, vec![1]).await.0, 429);
    sqlx::query("UPDATE moments SET created_at = now() - interval '25 hours' WHERE id = $1")
        .bind(id)
        .execute(&db)
        .await
        .unwrap();
    assert_eq!(ask(Method::GET, &beto.token, id, vec![]).await.0, 404);
    assert_eq!(moments::delete_expired(&db).await.unwrap(), 1);
    assert_eq!(ask(Method::PUT, &ana.token, extra, vec![1]).await.0, 204);
    assert_eq!(ask(Method::DELETE, &ana.token, extra, vec![]).await.0, 204);
    assert_eq!(ask(Method::GET, &ana.token, extra, vec![]).await.0, 404);
}

#[sqlx::test]
async fn envia_pela_conexao_aberta(db: PgPool) {
    let server = Server::start(db.clone()).await;
    let (ana, beto) = (server.person("ana").await, server.person("beto").await);
    let chat = server.chat(&ana, "beto").await;
    let mut ana_ws = server.socket(&ana).await;
    let mut send = async |request: i64, mut body: Value| {
        body["type"] = json!("send");
        body["request_id"] = json!(request);
        body["chat_id"] = json!(chat);
        let frame = Frame::text(body.to_string());
        ana_ws.0.send(frame).await.unwrap();
        ana_ws.next().await.unwrap()
    };
    let refused = send(1, message(1, "cedo")).await;
    assert_eq!(
        (&refused["type"], &refused["status"], &refused["code"]),
        (&json!("refused"), &json!(409), &json!("group_stale"))
    );
    server.open(&ana, &chat, 1).await;
    // O maior conteúdo aceito passa inteiro, e repetir devolve o mesmo envio.
    let body = message(1, &"x".repeat(24 * 1024));
    let first = send(2, body.clone()).await;
    assert_eq!(
        (&first["type"], &first["request_id"]),
        (&json!("sent"), &json!(2))
    );
    let again = send(3, body).await;
    assert_eq!((&again["id"], stored(&db).await), (&first["id"], 2));
    let big = send(4, message(1, &"x".repeat(24 * 1024 + 1))).await;
    assert_eq!(big["status"], 422);
    assert_eq!(server.queue(&beto, &chat).await.len(), 2);
}

#[sqlx::test]
async fn credencial_de_chamada_exige_sessao_e_nao_mostra_a_conta(db: PgPool) {
    let server = Server::start(db).await;
    let (status, _) = server
        .call(Method::GET, "/calls/relay", "", Value::Null)
        .await;
    assert_eq!(status, 401);
    let (ana, beto) = (server.person("ana").await, server.person("beto").await);
    let alias = async |person: &Person| {
        let relay = server.get("/calls/relay", &person.token).await;
        assert_eq!(relay["urls"][1], "turn:turn.exemplo.com:3478?transport=udp");
        assert_eq!(relay["expires_in"], 12 * 60 * 60);
        let name = relay["username"].as_str().unwrap().to_owned();
        assert!(!name.contains(&person.id));
        name.split_once(':').unwrap().1.to_owned()
    };
    assert_eq!(alias(&ana).await, alias(&ana).await);
    assert_ne!(alias(&ana).await, alias(&beto).await);
}

#[sqlx::test]
async fn excluir_a_conta_apaga_tudo_e_preserva_as_conversas_dos_outros(db: PgPool) {
    let server = Server::start(db.clone()).await;
    let (ana, beto) = (server.person("ana").await, server.person("beto").await);
    let _caio = server.person("caio").await;
    for person in [&ana, &beto] {
        server.publish(person, &["p1", "p2"]).await;
    }
    let pair = server.chat(&ana, "beto").await;
    assert_eq!(server.open(&ana, &pair, 1).await.0, 204);
    server.say(&ana, &pair, 1, "ainda não chegou").await;
    let (group, alone) = (Uuid::new_v4(), Uuid::new_v4());
    for (id, people) in [(group, json!(["beto", "caio"])), (alone, json!(["beto"]))] {
        let body = json!({ "usernames": people });
        let (status, body) = server
            .call(Method::PUT, &format!("/groups/{id}"), &ana.token, body)
            .await;
        assert_eq!(status, 200, "{body}");
    }
    let path = format!("/groups/{alone}/members/{}", beto.id);
    server
        .call(Method::DELETE, &path, &beto.token, Value::Null)
        .await;
    let mut socket = server.socket(&beto).await;

    let (status, _) = server
        .call(Method::DELETE, "/account", &ana.token, Value::Null)
        .await;
    assert_eq!(status, 204);
    assert_eq!(
        server
            .call(Method::GET, "/me", &ana.token, Value::Null)
            .await
            .0,
        401
    );
    assert_eq!(socket.next().await.unwrap()["type"], "members");

    let chats = server.get("/chats?groups=true", &beto.token).await;
    let find = |id: &str| {
        chats
            .as_array()
            .unwrap()
            .iter()
            .find(|c| c["id"] == *id)
            .cloned()
    };
    let peer = &find(&pair).unwrap()["peer"];
    assert_eq!(
        (&peer["name"], &peer["username"]),
        (&json!("Conta excluída"), &Value::Null)
    );
    let members = find(&group.to_string()).unwrap()["members"].clone();
    assert_eq!(members.as_array().unwrap().len(), 2);
    assert!(
        members
            .as_array()
            .unwrap()
            .iter()
            .any(|m| m["admin"] == true)
    );
    let waiting = server
        .get(&format!("/chats/{pair}/messages"), &beto.token)
        .await;
    assert_eq!(waiting, json!([]));
    let gone: i64 = sqlx::query_scalar("SELECT count(*) FROM chats WHERE id = $1")
        .bind(alone)
        .fetch_one(&db)
        .await
        .unwrap();
    assert_eq!(gone, 0);

    // O e-mail e o usuário ficam livres, e a conta nova não herda nada.
    let again = server.person("ana").await;
    assert_ne!(again.id, ana.id);
    assert_eq!(
        server.get("/chats?groups=true", &again.token).await,
        json!([])
    );
}

#[sqlx::test]
async fn excluir_pelo_site_exige_o_codigo_do_email(db: PgPool) {
    let server = Server::start(db.clone()).await;
    let ana = server.person("ana").await;
    sqlx::query("DELETE FROM login_requests")
        .execute(&db)
        .await
        .unwrap();
    let code = server.code_for("ana@exemplo.com").await;
    let wrong = if code == "000000" { "000001" } else { "000000" };
    let body = |code: &str| json!({ "email": "Ana@exemplo.com", "code": code });
    assert_eq!(server.post("/account/delete", "", body(wrong)).await.0, 422);
    server.get("/me", &ana.token).await;
    assert_eq!(server.post("/account/delete", "", body(&code)).await.0, 204);
    assert_eq!(
        server
            .call(Method::GET, "/me", &ana.token, Value::Null)
            .await
            .0,
        401
    );

    let code = server.code_for("ninguem@exemplo.com").await;
    let body = json!({ "email": "ninguem@exemplo.com", "code": code });
    assert_eq!(server.post("/account/delete", "", body).await.0, 404);
}

#[sqlx::test]
async fn bloquear_segura_as_mensagens_sem_avisar(db: PgPool) {
    let server = Server::start(db).await;
    let (ana, beto) = (server.person("ana").await, server.person("beto").await);
    for person in [&ana, &beto] {
        server.publish(person, &["p1", "p2"]).await;
    }
    let chat = server.chat(&ana, "beto").await;
    assert_eq!(server.open(&ana, &chat, 1).await.0, 204);
    let block = format!("/blocks/{}", ana.id);
    for _ in 0..2 {
        assert_eq!(
            server
                .call(Method::PUT, &block, &beto.token, Value::Null)
                .await
                .0,
            204
        );
    }
    let listed = server.get("/blocks", &beto.token).await;
    assert_eq!(listed[0]["username"], "ana");
    assert_eq!(server.get("/blocks", &ana.token).await, json!([]));

    let mut socket = server.socket(&beto).await;
    let first = server.say(&ana, &chat, 1, "oi?").await;
    let second = server.say(&ana, &chat, 1, "me responde").await;
    assert!(second["id"].as_i64() > first["id"].as_i64());
    let path = format!("/chats/{chat}/messages");
    let queue = server.get(&path, &beto.token).await;
    assert!(
        queue
            .as_array()
            .unwrap()
            .iter()
            .all(|e| e["kind"] == "welcome")
    );
    let (status, body) = server.post(&path, &beto.token, message(1, "não")).await;
    assert_eq!((status.as_u16(), &body["code"]), (409, &json!("blocked")));
    let group = json!({ "usernames": ["beto"] });
    let (status, body) = server
        .call(
            Method::PUT,
            &format!("/groups/{}", Uuid::new_v4()),
            &ana.token,
            group,
        )
        .await;
    assert_eq!(
        (status.as_u16(), &body["code"]),
        (409, &json!("user_unavailable"))
    );

    assert_eq!(
        server
            .call(Method::DELETE, &block, &beto.token, Value::Null)
            .await
            .0,
        204
    );
    server.say(&ana, &chat, 1, "voltei").await;
    // A primeira coisa que chega é a de depois do desbloqueio.
    let event = socket.next().await.unwrap();
    assert_eq!(event["envelope"]["payload"], b64("voltei"));
    server.say(&beto, &chat, 1, "oi").await;
}

#[sqlx::test]
async fn denuncia_chega_por_email_so_com_o_que_a_pessoa_mostrou(db: PgPool) {
    let server = Server::start(db).await;
    let (ana, beto) = (server.person("ana").await, server.person("beto").await);
    let caio = server.person("caio").await;
    let chat = server.chat(&ana, "beto").await;
    let body = json!({
        "user_id": beto.id, "chat_id": chat, "reason": "harassment", "details": "não para",
        "messages": [{ "text": "ofensa", "sent_at": 1 }],
    });
    assert_eq!(
        server.post("/reports", &caio.token, body.clone()).await.0,
        404
    );
    assert_eq!(server.post("/reports", &ana.token, body).await.0, 204);
    tokio::time::sleep(Duration::from_millis(100)).await;
    let (subject, text) = server.mails.lock().unwrap().last().unwrap().clone();
    assert_eq!(subject, "Denúncia no Phup: Assédio ou ofensa");
    for part in [
        "@beto",
        "@ana",
        "não para",
        "- ofensa",
        "phup-server suspender beto",
    ] {
        assert!(text.contains(part), "{part}: {text}");
    }
}

#[sqlx::test]
async fn conta_suspensa_nao_entra_nem_volta_se_excluindo(db: PgPool) {
    let server = Server::start(db.clone()).await;
    let ana = server.person("ana").await;
    accounts::moderate(&db, "suspender", "@Ana").await.unwrap();
    assert_eq!(
        server
            .call(Method::GET, "/me", &ana.token, Value::Null)
            .await
            .0,
        401
    );
    let old = "UPDATE login_requests SET created_at = now() - interval '2 hours'";
    let enter = async || {
        sqlx::query(old).execute(&db).await.unwrap();
        let code = server.code_for("ana@exemplo.com").await;
        let body = json!({ "email": "ana@exemplo.com", "code": code, "terms": "2026-12" });
        server.post("/auth/verify", "", body).await.0.as_u16()
    };
    assert_eq!(enter().await, 403);
    accounts::moderate(&db, "reativar", "ana").await.unwrap();
    assert_eq!(enter().await, 200);
    let terms: Option<String> =
        sqlx::query_scalar("SELECT terms FROM users WHERE username = 'ana'")
            .fetch_one(&db)
            .await
            .unwrap();
    assert_eq!(terms.as_deref(), Some("2026-12"));

    accounts::moderate(&db, "suspender", "ana").await.unwrap();
    sqlx::query(old).execute(&db).await.unwrap();
    let code = server.code_for("ana@exemplo.com").await;
    let body = json!({ "email": "ana@exemplo.com", "code": code });
    assert_eq!(server.post("/account/delete", "", body).await.0, 204);
    assert_eq!(enter().await, 403);
}

/// Alguém no painel, com o cookie da sessão.
struct Boss<'a> {
    server: &'a Server,
    cookie: String,
}

impl<'a> Boss<'a> {
    async fn enter(server: &'a Server) -> Self {
        let email = "chefe@exemplo.com";
        let (status, _) = server
            .post("/admin/code", "", json!({ "email": email }))
            .await;
        assert_eq!(status, 204);
        tokio::time::sleep(Duration::from_millis(100)).await;
        let code = server.mails.lock().unwrap().last().unwrap().1.clone();
        let response = server
            .http
            .post(format!("http://{}/v1/admin/login", server.host))
            .json(&json!({ "email": email, "code": code }))
            .send()
            .await
            .unwrap();
        assert_eq!(response.status(), 200);
        let cookie = response.headers()["set-cookie"].to_str().unwrap();
        for part in ["HttpOnly", "Secure", "SameSite=Strict", "Path=/v1/admin"] {
            assert!(cookie.contains(part), "{cookie}");
        }
        Self {
            server,
            cookie: cookie.split(';').next().unwrap().to_owned(),
        }
    }

    /// Sem esperar os 45 segundos entre um código e outro.
    async fn enter_again(server: &'a Server, db: &PgPool) -> Self {
        sqlx::query("DELETE FROM login_requests")
            .execute(db)
            .await
            .unwrap();
        Self::enter(server).await
    }

    async fn call(&self, method: Method, path: &str, body: Value) -> (StatusCode, Value) {
        let url = format!("http://{}/v1/admin{path}", self.server.host);
        let mut request = self
            .server
            .http
            .request(method.clone(), url)
            .header("cookie", &self.cookie);
        if method != Method::GET {
            request = request.json(&body);
        }
        let response = request.send().await.unwrap();
        let status = response.status();
        assert_eq!(response.headers()["cache-control"], "no-store");
        let text = response.text().await.unwrap();
        (status, serde_json::from_str(&text).unwrap_or(Value::Null))
    }

    async fn get(&self, path: &str) -> Value {
        let (status, body) = self.call(Method::GET, path, Value::Null).await;
        assert_eq!(status, 200, "{path}: {body}");
        body
    }

    async fn post(&self, path: &str, body: Value) -> u16 {
        self.call(Method::POST, path, body).await.0.as_u16()
    }
}

#[sqlx::test]
async fn painel_so_abre_para_quem_administra(db: PgPool) {
    let server = Server::start(db.clone()).await;
    let ana = server.person("ana").await;
    let paths = [
        "/admin/me",
        "/admin/overview",
        "/admin/accounts",
        "/admin/reports",
        "/admin/log",
        "/admin/system",
    ];
    for path in paths {
        // A sessão do app não vale aqui.
        let (status, _) = server
            .call(Method::GET, path, &ana.token, Value::Null)
            .await;
        assert_eq!(status, 401, "{path}");
    }
    let suspend = format!("/admin/accounts/{}/suspend", ana.id);
    assert_eq!(server.post(&suspend, &ana.token, json!({})).await.0, 401);

    // Quem não administra recebe a mesma resposta, mas nenhum código.
    let old = "UPDATE login_requests SET created_at = now() - interval '2 hours'";
    sqlx::query(old).execute(&db).await.unwrap();
    let sent = server.mails.lock().unwrap().len();
    let body = json!({ "email": "ana@exemplo.com" });
    assert_eq!(server.post("/admin/code", "", body).await.0, 204);
    tokio::time::sleep(Duration::from_millis(100)).await;
    assert_eq!(server.mails.lock().unwrap().len(), sent);
    // Nem com um código verdadeiro, pedido pelo app.
    sqlx::query(old).execute(&db).await.unwrap();
    let code = server.code_for("ana@exemplo.com").await;
    let body = json!({ "email": "ana@exemplo.com", "code": code });
    assert_eq!(server.post("/admin/login", "", body).await.0, 422);

    let boss = Boss::enter(&server).await;
    assert_eq!(boss.get("/me").await["email"], "chefe@exemplo.com");
    // Entrar no painel não cria conta no app nem derruba o celular de ninguém.
    assert_eq!(boss.get("/accounts").await["total"], 1);
    assert_eq!(boss.post("/logout", json!({})).await, 204);
    assert_eq!(boss.call(Method::GET, "/me", Value::Null).await.0, 401);

    let boss = Boss::enter_again(&server, &db).await;
    sqlx::query("UPDATE admin_sessions SET expires_at = now()")
        .execute(&db)
        .await
        .unwrap();
    assert_eq!(boss.call(Method::GET, "/me", Value::Null).await.0, 401);
}

#[sqlx::test]
async fn painel_resolve_denuncias_e_registra(db: PgPool) {
    let server = Server::start(db.clone()).await;
    let (ana, beto) = (server.person("ana").await, server.person("beto").await);
    let chat = server.chat(&ana, "beto").await;
    let mut socket = server.socket(&beto).await;
    for reason in ["spam", "child_safety"] {
        let body = json!({
            "user_id": beto.id, "chat_id": chat, "reason": reason, "details": "não para",
            "messages": [{ "text": "ofensa", "sent_at": 1 }],
        });
        assert_eq!(server.post("/reports", &ana.token, body).await.0, 204);
    }
    let boss = Boss::enter(&server).await;
    let overview = boss.get("/overview").await;
    assert_eq!(overview["totals"]["reports_open"], 2);
    assert_eq!(overview["totals"]["reports_child_safety"], 1);
    assert_eq!(overview["totals"]["accounts"], 2);
    assert_eq!(overview["online"], 1);
    let days = overview["days"].as_array().unwrap();
    assert_eq!(days.len(), 30);
    assert_eq!(days[29]["signups"], 2);
    assert_eq!(days[29]["active"], 2);
    assert_eq!(days[0]["active"], Value::Null);

    let open = boss.get("/reports?status=open").await;
    // Risco a criança aparece primeiro.
    assert_eq!(open["items"][0]["reason"], "child_safety");
    assert_eq!(open["items"][0]["reported_total"], 2);
    let id = open["items"][0]["id"].as_str().unwrap();
    let report = boss.get(&format!("/reports/{id}")).await;
    assert_eq!(report["messages"][0]["text"], "ofensa");
    assert_eq!(report["report"]["reporter_username"], "ana");

    let decide = json!({ "outcome": "suspended", "note": "comunicado" });
    let path = format!("/reports/{id}/resolve");
    assert_eq!(boss.post(&path, decide.clone()).await, 204);
    assert_eq!(boss.post(&path, decide).await, 409);
    // A pessoa cai na hora.
    assert_eq!(socket.next().await, None);
    let me = server
        .call(Method::GET, "/me", &beto.token, Value::Null)
        .await;
    assert_eq!(me.0, 401);
    assert_eq!(boss.get("/reports?status=open").await["total"], 1);
    let done = boss.get("/reports?status=resolved").await;
    assert_eq!(done["items"][0]["resolved_by"], "chefe@exemplo.com");
    assert_eq!(done["items"][0]["reported_suspended"], true);

    let other = boss.get("/reports?status=open").await["items"][0]["id"].clone();
    let other = other.as_str().unwrap();
    let dismiss = json!({ "outcome": "dismissed" });
    let path = format!("/reports/{other}");
    assert_eq!(boss.post(&format!("{path}/resolve"), dismiss).await, 204);
    assert_eq!(boss.post(&format!("{path}/reopen"), json!({})).await, 204);
    assert_eq!(boss.get("/reports?status=open").await["total"], 1);

    let account = format!("/accounts/{}", beto.id);
    let back = format!("{account}/reactivate");
    assert_eq!(boss.post(&back, json!({})).await, 204);
    let details = boss.get(&account).await;
    assert_eq!(details["account"]["suspended_at"], Value::Null);
    assert_eq!(details["details"]["chats"], 1);
    assert_eq!(details["reports"].as_array().unwrap().len(), 2);
    let log = boss.get("/log").await;
    let actions: Vec<_> = log["items"]
        .as_array()
        .unwrap()
        .iter()
        .map(|entry| entry["action"].as_str().unwrap())
        .collect();
    assert_eq!(
        actions,
        [
            "reactivate",
            "report_reopened",
            "report_dismissed",
            "report_suspended",
            "login"
        ]
    );
    assert_eq!(log["items"][3]["note"], "comunicado");
}

#[sqlx::test]
async fn painel_busca_e_desconecta_contas(db: PgPool) {
    let server = Server::start(db.clone()).await;
    let ana = server.person("ana_1").await;
    server.person("anax1").await;
    let boss = Boss::enter(&server).await;
    // O sublinhado é um sublinhado, e não qualquer letra.
    let found = boss.get("/accounts?q=ana_1").await;
    assert_eq!(found["total"], 1);
    assert_eq!(found["items"][0]["email"], "ana_1@exemplo.com");
    assert_eq!(boss.get("/accounts?q=%25").await["total"], 0);
    assert_eq!(boss.get("/accounts?q=@ANA").await["total"], 2);
    assert_eq!(boss.get("/accounts?status=suspended").await["total"], 0);
    assert_eq!(boss.get("/accounts?page=1").await["items"], json!([]));

    let account = format!("/accounts/{}", ana.id);
    let action = format!("{account}/disconnect");
    assert_eq!(boss.post(&action, json!({})).await, 204);
    let me = server
        .call(Method::GET, "/me", &ana.token, Value::Null)
        .await;
    assert_eq!(me.0, 401);
    let row = &boss.get(&account).await["account"];
    assert_eq!(row["last_used_at"], Value::Null);
    let action = format!("{account}/explodir");
    assert_eq!(boss.post(&action, json!({})).await, 404);
    let system = boss.get("/system").await;
    assert_eq!(system["services"]["review"], true);
    assert_eq!(system["admins"], json!(["chefe@exemplo.com"]));

    // Uma conta excluída some da lista e não pode mais ser mexida.
    sqlx::query("UPDATE users SET email = NULL, username = NULL WHERE username = 'ana_1'")
        .execute(&db)
        .await
        .unwrap();
    assert_eq!(boss.get("/accounts").await["total"], 1);
    let action = format!("{account}/suspend");
    assert_eq!(boss.post(&action, json!({})).await, 404);
}

#[sqlx::test]
async fn painel_corrige_a_idade(db: PgPool) {
    let server = Server::start(db.clone()).await;
    let (leo, mae) = (server.person("leo").await, server.person("mae").await);
    set_age(&db, &leo, 14).await;
    set_age(&db, &mae, 40).await;
    assert_eq!(server.link(&leo, &mae).await.0, 204);
    let boss = Boss::enter(&server).await;
    let path = format!("/accounts/{}/birth", mae.id);

    for (birth, note) in [
        ("1980-05-01", ""),
        ("1980-02-31", "x"),
        ("ontem", "x"),
        ("2024-01-01", "x"),
        ("1850-01-01", "x"),
    ] {
        let body = json!({ "birth": birth, "note": note });
        assert_eq!(boss.post(&path, body).await, 422, "{birth}");
    }
    let body = json!({ "birth": "1980-05-01", "note": "Conferido por e-mail" });
    assert_eq!(boss.post(&path, body).await, 204);
    let seen = boss.get(&format!("/accounts/{}", mae.id)).await;
    assert_eq!(seen["details"]["birth_date"], "1980-05-01");
    assert_eq!(seen["details"]["wards"], 1);
    assert_eq!(seen["log"][0]["action"], "birth_corrected");
    assert_eq!(
        server.get("/guardian", &leo.token).await["guardian"]["username"],
        "mae"
    );

    // Sem a idade confirmada, ela deixa de ser guardiã e pode mandar outro documento.
    let body = json!({ "birth": null, "note": "Documento trocado" });
    assert_eq!(boss.post(&path, body).await, 204);
    assert_eq!(server.get("/guardian", &mae.token).await["verified"], false);
    assert_eq!(
        server.get("/guardian", &leo.token).await["guardian"],
        Value::Null
    );
}

#[sqlx::test]
async fn revisor_entra_com_codigo_fixo_sem_email(db: PgPool) {
    let server = Server::start(db).await;
    let email = json!({ "email": "revisor@exemplo.com" });
    assert_eq!(server.post("/auth/code", "", email).await.0, 204);
    assert!(server.mails.lock().unwrap().is_empty());
    let body = json!({ "email": "revisor@exemplo.com", "code": "246810" });
    assert_eq!(server.post("/auth/verify", "", body).await.0, 200);
    // O código fixo não serve para mais ninguém.
    server.code_for("ana@exemplo.com").await;
    let body = json!({ "email": "ana@exemplo.com", "code": "246810" });
    assert_eq!(server.post("/auth/verify", "", body).await.0, 422);
}

#[sqlx::test]
async fn pagina_do_qr_code(db: PgPool) {
    let server = Server::start(db).await;
    let open = |path: &str| {
        let url = format!("http://{}/u/{path}", server.host);
        server.http.get(url).send()
    };
    // Vale para qualquer usuário possível: a página não conta quem tem conta.
    let page = open("Ana_1").await.unwrap();
    assert_eq!(page.status(), 200);
    assert!(page.text().await.unwrap().contains("phup://u/ana_1\""));
    for path in ["an", "1ana", "%3Cscript%3E", "ana%22"] {
        assert_eq!(open(path).await.unwrap().status(), 404, "{path}");
    }
}

#[sqlx::test]
async fn paginas_publicas_abrem(db: PgPool) {
    let server = Server::start(db).await;
    for path in [
        "",
        "privacidade",
        "termos",
        "seguranca-infantil",
        "excluir-conta",
        "estilo.css",
    ] {
        let url = format!("http://{}/{path}", server.host);
        let response = server.http.get(url).send().await.unwrap();
        assert_eq!(response.status(), 200, "{path}");
        assert!(response.headers().contains_key("content-security-policy"));
    }
}

#[sqlx::test]
async fn posicao_fica_so_a_ultima_e_so_para_a_conversa(db: PgPool) {
    let server = Server::start(db.clone()).await;
    let (ana, beto, eva) = (
        server.person("ana").await,
        server.person("beto").await,
        server.person("eva").await,
    );
    let chat = server.group(&ana, &["beto"]).await;
    let other = server.chat(&eva, "beto").await;
    let id = Uuid::new_v4();
    let put = async |person: &Person, chat: &str, id: Uuid, text: &str, seconds: i64| {
        let body = json!({ "payload": b64(text), "seconds": seconds });
        let path = format!("/chats/{chat}/positions/{id}");
        let (status, _) = server.call(Method::PUT, &path, &person.token, body).await;
        status.as_u16()
    };
    let mut socket = server.socket(&beto).await;
    assert_eq!(put(&ana, &chat, id, "aqui", 900).await, 204);
    let event = socket.next().await.unwrap();
    assert_eq!(
        event,
        json!({ "type": "position", "id": id, "chat_id": chat, "payload": b64("aqui") })
    );
    assert_eq!(put(&ana, &chat, id, "ali", 900).await, 204);
    let seen = json!([{ "id": id, "chat_id": chat, "payload": b64("ali") }]);
    assert_eq!(server.get("/positions", &beto.token).await, seen);
    // Nem quem envia nem quem é de fora recebe.
    assert_eq!(server.get("/positions", &ana.token).await, json!([]));
    assert_eq!(server.get("/positions", &eva.token).await, json!([]));
    assert_eq!(put(&eva, &chat, id, "x", 900).await, 404);
    assert_eq!(put(&eva, &other, id, "x", 900).await, 409);
    assert_eq!(put(&beto, &chat, id, "x", 900).await, 409);
    for (text, seconds) in [("", 900), ("x", 0), ("x", 24 * 60 * 60)] {
        assert_eq!(put(&ana, &chat, Uuid::new_v4(), text, seconds).await, 422);
    }
    assert_eq!(
        put(&ana, &chat, Uuid::new_v4(), &"x".repeat(1025), 900).await,
        422
    );

    // Vencida, não volta e some do banco.
    sqlx::query("UPDATE positions SET expires_at = now() - interval '1 second'")
        .execute(&db)
        .await
        .unwrap();
    assert_eq!(server.get("/positions", &beto.token).await, json!([]));
    assert_eq!(put(&ana, &chat, id, "x", 900).await, 409);
    assert_eq!(positions::delete_expired(&db).await.unwrap(), 1);

    // Quem sai do grupo para de aparecer nele.
    assert_eq!(put(&beto, &chat, Uuid::new_v4(), "b", 900).await, 204);
    let path = format!("/groups/{chat}/members/{}", beto.id);
    let (status, _) = server
        .call(Method::DELETE, &path, &beto.token, Value::Null)
        .await;
    assert_eq!(status, 204);
    assert_eq!(server.get("/positions", &ana.token).await, json!([]));

    // Bloquear esconde o que já estava no ar e o que vier.
    let live = Uuid::new_v4();
    assert_eq!(put(&eva, &other, live, "e", 900).await, 204);
    let block = format!("/blocks/{}", eva.id);
    server
        .call(Method::PUT, &block, &beto.token, Value::Null)
        .await;
    assert_eq!(server.get("/positions", &beto.token).await, json!([]));
    assert_eq!(put(&eva, &other, live, "novo", 900).await, 204);
    server
        .call(Method::DELETE, &block, &beto.token, Value::Null)
        .await;
    assert_eq!(
        server.get("/positions", &beto.token).await[0]["payload"],
        b64("e")
    );
}

#[sqlx::test]
async fn chave_dos_gifs_so_para_quem_entrou(db: PgPool) {
    let server = Server::start(db).await;
    let ana = server.person("ana").await;
    let search = json!({ "url": "https://exemplo.com", "key": "chave" });
    assert_eq!(server.get("/gifs", &ana.token).await, search);
    let (status, _) = server.call(Method::GET, "/gifs", "", Value::Null).await;
    assert_eq!(status, 401);
}

// Guardião

/// O que a leitura do documento vai gravar.
async fn set_age(db: &PgPool, person: &Person, years: i32) {
    sqlx::query(
        "UPDATE users SET birth_date = current_date - make_interval(years => $2) WHERE id = $1::uuid",
    )
    .bind(&person.id)
    .bind(years)
    .execute(db)
    .await
    .unwrap();
}

impl Server {
    async fn link(&self, minor: &Person, guardian: &Person) -> (StatusCode, Value) {
        let (status, body) = self.post("/guardian/code", &minor.token, json!({})).await;
        assert_eq!(status, 200, "{body}");
        let body = json!({ "code": body["code"], "responsible": true });
        self.post("/wards", &guardian.token, body).await
    }

    async fn decide(&self, guardian: &Person, minor: &Person, index: usize, approved: bool) {
        let approvals = self
            .get(&format!("/wards/{}", minor.id), &guardian.token)
            .await;
        let id = approvals[index]["id"].as_str().unwrap();
        let path = format!("/wards/{}/approvals/{id}", minor.id);
        let (status, body) = self
            .call(
                Method::PUT,
                &path,
                &guardian.token,
                json!({ "approved": approved }),
            )
            .await;
        assert_eq!(status, 204, "{body}");
    }

    async fn try_chat(&self, from: &Person, username: &str) -> Value {
        let body = json!({ "username": username });
        self.post("/chats", &from.token, body).await.1["code"].clone()
    }
}

#[sqlx::test]
async fn menor_de_16_so_conversa_com_guardiao_e_contato_aprovado(db: PgPool) {
    let server = Server::start(db.clone()).await;
    let (leo, mae, beto) = (
        server.person("leo").await,
        server.person("mae").await,
        server.person("beto").await,
    );
    set_age(&db, &leo, 14).await;
    assert_eq!(server.try_chat(&leo, "beto").await, "guardian_required");

    // Só vira guardião quem comprovou ser adulto.
    let (status, body) = server.link(&leo, &mae).await;
    assert_eq!(
        (status.as_u16(), &body["code"]),
        (409, &json!("guardian_not_adult"))
    );
    set_age(&db, &mae, 40).await;
    assert_eq!(server.link(&leo, &mae).await.0, 204);
    let status = server.get("/guardian", &leo.token).await;
    assert_eq!(status["guardian"]["username"], "mae");
    assert_eq!(status["required"], true);
    assert_eq!(status["documents"], true);
    let (_, _) = server
        .call(
            Method::PUT,
            "/push",
            &mae.token,
            json!({ "token": "celular-da-mae" }),
        )
        .await;

    // Com o guardião, não precisa de aprovação.
    server.chat(&leo, "mae").await;

    // O pedido de antes do vínculo já espera a resposta.
    let mut mae_ws = server.socket(&mae).await;
    let mut beto_ws = server.socket(&beto).await;
    assert_eq!(server.try_chat(&leo, "beto").await, "approval_pending");
    assert_eq!(server.try_chat(&beto, "leo").await, "approval_pending");
    let wards = server.get("/wards", &mae.token).await;
    assert_eq!(wards[0]["pending"], 1);
    server.decide(&mae, &leo, 0, true).await;
    assert_eq!(mae_ws.next().await.unwrap()["type"], "guardian");
    let event = beto_ws.next().await.unwrap();
    assert_eq!(event["type"], "members");

    let chat = server.chat(&leo, "beto").await;
    assert_eq!(event["chat_id"], chat);
    server.publish(&beto, &["p1"]).await;
    assert_eq!(server.open(&leo, &chat, 1).await.0, 204);
    server.say(&leo, &chat, 1, "oi").await;
    server.say(&beto, &chat, 1, "oi, leo").await;

    // Mudar de ideia para a conversa dos dois lados, sem contar a quem está do outro.
    server.decide(&mae, &leo, 0, false).await;
    let path = format!("/chats/{chat}/messages");
    for (person, code) in [(&leo, "contact_refused"), (&beto, "contact_paused")] {
        let (_, body) = server.post(&path, &person.token, message(1, "ei")).await;
        assert_eq!(body["code"], code);
    }
    assert_eq!(server.try_chat(&beto, "leo").await, "approval_pending");

    // O celular do guardião é avisado uma vez por pedido novo.
    let eva = server.person("eva").await;
    server.pushes.lock().unwrap().clear();
    for _ in 0..2 {
        assert_eq!(server.try_chat(&eva, "leo").await, "approval_pending");
    }
    tokio::time::sleep(Duration::from_millis(300)).await;
    assert_eq!(*server.pushes.lock().unwrap(), ["celular-da-mae"]);
}

#[sqlx::test]
async fn aprovacao_e_so_do_guardiao_do_adolescente(db: PgPool) {
    let server = Server::start(db.clone()).await;
    let (leo, mae, beto) = (
        server.person("leo").await,
        server.person("mae").await,
        server.person("beto").await,
    );
    set_age(&db, &leo, 14).await;
    set_age(&db, &mae, 40).await;
    set_age(&db, &beto, 40).await;
    server.link(&leo, &mae).await;
    server.try_chat(&beto, "leo").await;
    let path = format!("/wards/{}", leo.id);
    let approvals = server.get(&path, &mae.token).await;
    assert_eq!(approvals[0]["people"][0]["username"], "beto");
    let decision = format!("{path}/approvals/{}", approvals[0]["id"].as_str().unwrap());
    for person in [&beto, &leo] {
        let (status, _) = server
            .call(Method::GET, &path, &person.token, Value::Null)
            .await;
        assert_eq!(status, 404);
        let (status, _) = server
            .call(
                Method::PUT,
                &decision,
                &person.token,
                json!({ "approved": true }),
            )
            .await;
        assert_eq!(status, 404);
    }

    // O adolescente não desfaz o vínculo antes dos 16, nem troca de guardião.
    let (status, _) = server
        .call(Method::DELETE, "/guardian", &leo.token, Value::Null)
        .await;
    assert_eq!(status, 409);
    let (status, _) = server.post("/guardian/code", &leo.token, json!({})).await;
    assert_eq!(status, 409);
    set_age(&db, &leo, 16).await;
    let (status, _) = server
        .call(Method::DELETE, "/guardian", &leo.token, Value::Null)
        .await;
    assert_eq!(status, 204);
    server.chat(&leo, "beto").await;
}

#[sqlx::test]
async fn grupo_espera_a_aprovacao_de_cada_guardiao(db: PgPool) {
    let server = Server::start(db.clone()).await;
    let (leo, mae, beto) = (
        server.person("leo").await,
        server.person("mae").await,
        server.person("beto").await,
    );
    server.person("caio").await;
    set_age(&db, &leo, 14).await;
    set_age(&db, &mae, 40).await;
    server.link(&leo, &mae).await;

    let members = async |chat: &str| {
        let listed = server.get("/chats?groups=true", &beto.token).await;
        let chats = listed.as_array().unwrap().clone();
        let found = chats.iter().find(|c| c["id"] == chat).unwrap();
        found["members"].as_array().unwrap().len()
    };
    let chat = server.group(&beto, &["leo", "caio"]).await;
    assert_eq!(members(&chat).await, 2);
    server.decide(&mae, &leo, 0, true).await;
    assert_eq!(members(&chat).await, 3);
    server.decide(&mae, &leo, 0, false).await;
    assert_eq!(members(&chat).await, 2);

    // Só com quem depende de aprovação, o grupo existe e espera.
    let alone = server.group(&beto, &["leo"]).await;
    assert_eq!(members(&alone).await, 1);

    // O adolescente só leva para um grupo quem já foi aprovado.
    let path = format!("/groups/{}", Uuid::new_v4());
    let body = json!({ "usernames": ["mae", "beto"] });
    let (_, refused) = server.call(Method::PUT, &path, &leo.token, body).await;
    assert_eq!(refused["code"], "contact_not_approved");
    server.group(&leo, &["mae"]).await;
}

#[sqlx::test]
async fn dois_adolescentes_precisam_dos_dois_guardioes(db: PgPool) {
    let server = Server::start(db.clone()).await;
    let (leo, mae, bia, pai) = (
        server.person("leo").await,
        server.person("mae").await,
        server.person("bia").await,
        server.person("pai").await,
    );
    for (minor, adult) in [(&leo, &mae), (&bia, &pai)] {
        set_age(&db, minor, 14).await;
        set_age(&db, adult, 40).await;
        server.link(minor, adult).await;
    }
    assert_eq!(server.try_chat(&leo, "bia").await, "approval_pending");
    server.decide(&mae, &leo, 0, true).await;
    assert_eq!(server.try_chat(&leo, "bia").await, "approval_pending");
    server.decide(&pai, &bia, 0, true).await;
    server.chat(&leo, "bia").await;

    // Sem o guardião, a conta volta a esperar.
    server
        .call(Method::DELETE, "/account", &mae.token, Value::Null)
        .await;
    assert_eq!(server.try_chat(&leo, "bia").await, "guardian_required");
    assert_eq!(
        server.get("/guardian", &leo.token).await["guardian"],
        Value::Null
    );
}

// Documento

/// Uma Didit de mentira. A "foto" traz a resposta depois dos primeiros bytes de um JPEG.
async fn didit() -> String {
    use axum::{Json, Router, body::Bytes, extract::DefaultBodyLimit, http, routing::post};
    let router = Router::new().route(
        "/v3/id-verification/",
        post(async |headers: http::HeaderMap, body: Bytes| {
            assert_eq!(headers["x-api-key"], "chave-didit");
            let text = String::from_utf8_lossy(&body);
            // As fotos não podem ficar guardadas lá.
            let (_, rest) = text.split_once("name=\"save_api_request\"").unwrap();
            assert!(rest.trim_start().starts_with("false"));
            let (_, rest) = text.split_once("<<").unwrap();
            let (answer, _) = rest.split_once(">>").unwrap();
            let answer: Value = serde_json::from_str(answer).unwrap();
            let status = answer["http"].as_u64().unwrap_or(200) as u16;
            (http::StatusCode::from_u16(status).unwrap(), Json(answer))
        })
        .layer(DefaultBodyLimit::disable()),
    );
    let listener = tokio::net::TcpListener::bind("127.0.0.1:0").await.unwrap();
    let url = format!("http://{}", listener.local_addr().unwrap());
    tokio::spawn(async move { axum::serve(listener, router).await.unwrap() });
    url
}

fn photo(answer: Value) -> Value {
    let mut bytes = b"\xFF\xD8\xFF".to_vec();
    bytes.extend(format!("<<{answer}>>").bytes());
    json!({ "front": base64::engine::general_purpose::STANDARD.encode(bytes) })
}

fn approved(birth: &str, name: &str) -> Value {
    json!({ "id_verification": {
        "status": "Approved", "date_of_birth": birth, "full_name": name, "warnings": []
    }})
}

#[sqlx::test]
async fn documento_confirma_a_idade_uma_vez(db: PgPool) {
    let server = Server::start(db.clone()).await;
    let ana = server.person("ana").await;
    let send = async |answer: Value| {
        let (status, body) = server.post("/age", &ana.token, photo(answer)).await;
        (
            status.as_u16(),
            body["code"].as_str().unwrap_or("").to_owned(),
        )
    };
    let refused = |risk: &str| {
        json!({ "id_verification": {
            "status": "Declined", "date_of_birth": "1990-05-01",
            "warnings": [{ "risk": risk, "log_type": "error" }]
        }})
    };
    let (_, body) = server
        .post("/age", &ana.token, json!({ "front": b64("texto") }))
        .await;
    assert_eq!(body["code"], "document_invalid");
    // Falhas do serviço e a chave do sandbox não gastam tentativas nem confirmam ninguém.
    for _ in 0..6 {
        assert_eq!(send(json!({ "http": 403 })).await.0, 502);
        assert_eq!(send(approved("1990-05-01", "Sandbox User")).await.0, 502);
    }
    assert_eq!(
        send(refused("DOCUMENT_EXPIRED")).await,
        (422, "document_expired".into())
    );
    assert_eq!(
        send(refused("SCREEN_CAPTURE_DETECTED")).await,
        (422, "document_not_original".into())
    );
    assert_eq!(
        send(json!({ "http": 400, "error": "COULD_NOT_RECOGNIZE_DOCUMENT" })).await,
        (422, "document_unreadable".into())
    );
    assert_eq!(
        send(approved("2024-01-01", "Ana")).await,
        (409, "too_young".into())
    );
    assert_eq!(server.get("/guardian", &ana.token).await["verified"], false);
    assert_eq!(send(approved("1990-05-01", "Ana")).await.0, 204);
    let status = server.get("/guardian", &ana.token).await;
    assert_eq!(
        (&status["verified"], &status["adult"]),
        (&json!(true), &json!(true))
    );
    assert_eq!(
        send(approved("2012-05-01", "Ana")).await,
        (409, "already_verified".into())
    );

    let beto = server.person("beto").await;
    for expected in [422, 422, 422, 422, 422, 429] {
        let (status, _) = server
            .post("/age", &beto.token, photo(refused("DOCUMENT_EXPIRED")))
            .await;
        assert_eq!(status, expected);
    }
    sqlx::query("UPDATE document_checks SET created_at = now() - interval '25 hours' WHERE user_id = $1::uuid")
        .bind(&beto.id)
        .execute(&db)
        .await
        .unwrap();
    assert_eq!(age::delete_expired(&db).await.unwrap(), 5);
}
