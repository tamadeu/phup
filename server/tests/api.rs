use std::{
    net::SocketAddr,
    sync::{Arc, Mutex},
    time::Duration,
};

use futures_util::{SinkExt, StreamExt};
use phup_server::{App, hub::Hub, mail::Mailer, router};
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
}

struct Person {
    id: String,
    token: String,
}

impl Server {
    async fn start(db: PgPool) -> Self {
        let mails = Arc::default();
        let app = App {
            db,
            mailer: Mailer::Memory(Arc::clone(&mails)),
            hub: Hub::default(),
            secret: "segredo-de-teste".into(),
            trust_proxy: false,
        };
        let listener = tokio::net::TcpListener::bind("127.0.0.1:0").await.unwrap();
        let host = listener.local_addr().unwrap().to_string();
        let service = router(app).into_make_service_with_connect_info::<SocketAddr>();
        tokio::spawn(async move { axum::serve(listener, service).await.unwrap() });
        let http = reqwest::Client::builder().no_proxy().build().unwrap();
        Self { host, http, mails }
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

    async fn say(&self, from: &Person, chat: &str, text: &str) -> Value {
        let body = json!({ "client_id": Uuid::new_v4(), "text": text });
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

#[sqlx::test]
async fn conversa_em_tempo_real(db: PgPool) {
    let server = Server::start(db).await;
    let (ana, beto) = (server.person("ana").await, server.person("beto").await);
    let (mut ana_ws, mut beto_ws) = (server.socket(&ana).await, server.socket(&beto).await);

    let chat = server.chat(&ana, "@Beto").await;
    assert_eq!(server.chat(&beto, "ana").await, chat);

    let typing = json!({ "type": "typing", "chat_id": chat }).to_string();
    ana_ws.0.send(Frame::text(typing)).await.unwrap();
    let event = beto_ws.next().await.unwrap();
    assert_eq!(
        (&event["type"], &event["user_id"]),
        (&json!("typing"), &json!(ana.id))
    );

    let sent = server.say(&ana, &chat, "  oi, Beto  ").await;
    assert_eq!(sent["text"], "oi, Beto");
    for socket in [&mut ana_ws, &mut beto_ws] {
        assert_eq!(socket.next().await.unwrap()["message"], sent);
    }
    let listed = server.get("/chats", &beto.token).await;
    assert_eq!(listed[0]["unread"], 1);
    assert_eq!(listed[0]["peer"]["name"], "ANA");
    assert_eq!(listed[0]["last_message"], sent);

    // O recibo não passa da última mensagem, mesmo com um id absurdo.
    let body = json!({ "message_id": 999_999, "read": true });
    let (status, _) = server
        .post(&format!("/chats/{chat}/receipt"), &beto.token, body)
        .await;
    assert_eq!(status, 204);
    let event = ana_ws.next().await.unwrap();
    assert_eq!(event["type"], "receipt");
    assert_eq!(
        (&event["read_id"], &event["delivered_id"]),
        (&sent["id"], &sent["id"])
    );
    assert_eq!(server.get("/chats", &beto.token).await[0]["unread"], 0);
    assert_eq!(
        server.get("/chats", &ana.token).await[0]["peer_read_id"],
        sent["id"]
    );
}

#[sqlx::test]
async fn reenviar_nao_duplica(db: PgPool) {
    let server = Server::start(db).await;
    let (ana, beto) = (server.person("ana").await, server.person("beto").await);
    let chat = server.chat(&ana, "beto").await;
    let path = format!("/chats/{chat}/messages");
    let body = json!({ "client_id": Uuid::new_v4(), "text": "oi" });

    let first = server.post(&path, &ana.token, body.clone()).await;
    let second = server.post(&path, &ana.token, body.clone()).await;
    assert_eq!(first, second);
    assert_eq!(server.post(&path, &beto.token, body).await.0, 409);
    assert_eq!(
        server
            .get(&path, &ana.token)
            .await
            .as_array()
            .unwrap()
            .len(),
        1
    );
}

#[sqlx::test]
async fn pagina_o_historico(db: PgPool) {
    let server = Server::start(db).await;
    let ana = server.person("ana").await;
    server.person("beto").await;
    let chat = server.chat(&ana, "beto").await;
    for n in 1..=60 {
        server.say(&ana, &chat, &n.to_string()).await;
    }
    let page = async |query: String| {
        let page = server
            .get(&format!("/chats/{chat}/messages{query}"), &ana.token)
            .await;
        let page = page.as_array().unwrap().clone();
        let text = |m: &Value| m["text"].as_str().unwrap().to_owned();
        let first = page[0]["id"].clone();
        (
            page.len(),
            text(&page[0]),
            text(page.last().unwrap()),
            first,
        )
    };
    let latest = page(String::new()).await;
    assert_eq!((latest.0, &*latest.1, &*latest.2), (50, "11", "60"));
    let older = page(format!("?before={}", latest.3)).await;
    assert_eq!((older.0, &*older.1, &*older.2), (10, "1", "10"));
    let newer = page(format!("?after={}", older.3)).await;
    assert_eq!((newer.0, &*newer.1, &*newer.2), (50, "2", "51"));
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
    server.say(&ana, &chat, "segredo").await;

    let messages = format!("/chats/{chat}/messages");
    let (status, _) = server
        .call(Method::GET, &messages, &eva.token, Value::Null)
        .await;
    assert_eq!(status, 404);
    let body = json!({ "client_id": Uuid::new_v4(), "text": "oi" });
    assert_eq!(server.post(&messages, &eva.token, body).await.0, 404);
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
