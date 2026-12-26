//! Painel de administração: números do serviço, contas e denúncias.
//!
//! Quem administra não vê mais do que o servidor já conhece. Conversas, nomes de grupos e com quem
//! cada pessoa fala ficam de fora: das relações, só aparecem totais.

use std::net::SocketAddr;

use axum::{
    Json, Router,
    extract::{ConnectInfo, FromRequestParts, Path, Query, State},
    http::{
        HeaderMap, StatusCode,
        header::{CACHE_CONTROL, COOKIE, SET_COOKIE},
        request::Parts,
    },
    middleware::{self, Next},
    response::{IntoResponse, Response},
    routing::{get, post},
};
use rand::Rng;
use serde::{Deserialize, Serialize};
use serde_json::{Value, json};
use sqlx::{FromRow, PgConnection, PgPool};
use uuid::Uuid;

use crate::{
    App, accounts, age,
    auth::{self, client_ip, hash_token, normalize_email, spend_code},
    error::{Error, Result},
    hub::Event,
    push::Pusher,
};

const COOKIE_NAME: &str = "phup_admin";
const HOURS: i32 = 12;
const PAGE: i64 = 25;
const MAX_NOTE: usize = 1_000;

pub fn router() -> Router<App> {
    Router::new()
        .route("/code", post(request_code))
        .route("/login", post(login))
        .route("/logout", post(logout))
        .route("/me", get(me))
        .route("/overview", get(overview))
        .route("/accounts", get(accounts_page))
        .route("/accounts/{id}", get(account))
        .route("/accounts/{id}/birth", post(correct_birth))
        .route("/accounts/{id}/{action}", post(act_on_account))
        .route("/reports", get(reports_page))
        .route("/reports/{id}", get(report))
        .route("/reports/{id}/resolve", post(resolve))
        .route("/reports/{id}/reopen", post(reopen))
        .route("/log", get(log_page))
        .route("/system", get(system))
        .layer(middleware::from_fn(private))
}

/// Nada daqui pode sobrar na memória do navegador ou de um proxy.
async fn private(request: axum::extract::Request, next: Next) -> Response {
    let mut response = next.run(request).await;
    let headers = response.headers_mut();
    headers.insert(CACHE_CONTROL, "no-store".parse().expect("cabeçalho válido"));
    response
}

/// Quem está no painel. Tirar o e-mail da configuração encerra o acesso na hora.
pub struct Admin {
    email: String,
}

impl FromRequestParts<App> for Admin {
    type Rejection = Error;

    async fn from_request_parts(parts: &mut Parts, app: &App) -> Result<Self> {
        let token = cookie(&parts.headers).ok_or(Error::UNAUTHORIZED)?;
        let email: String = sqlx::query_scalar(
            "SELECT email FROM admin_sessions WHERE token_hash = $1 AND expires_at > now()",
        )
        .bind(hash_token(token))
        .fetch_optional(&app.db)
        .await?
        .ok_or(Error::UNAUTHORIZED)?;
        if app.admins.contains(&email) {
            Ok(Self { email })
        } else {
            Err(Error::UNAUTHORIZED)
        }
    }
}

fn cookie(headers: &HeaderMap) -> Option<&str> {
    headers
        .get_all(COOKIE)
        .iter()
        .filter_map(|v| v.to_str().ok())
        .flat_map(|v| v.split(';'))
        .find_map(|pair| pair.trim().strip_prefix(COOKIE_NAME)?.strip_prefix('='))
}

fn set_cookie(token: &str, seconds: i32) -> String {
    // Strict: um link ou formulário de outro site nunca leva a sessão junto.
    format!(
        "{COOKIE_NAME}={token}; Path=/v1/admin; Max-Age={seconds}; HttpOnly; Secure; SameSite=Strict"
    )
}

#[derive(Deserialize)]
struct CodeRequest {
    email: String,
}

/// A resposta é a mesma para qualquer e-mail, para não revelar quem administra.
async fn request_code(
    State(app): State<App>,
    ConnectInfo(peer): ConnectInfo<SocketAddr>,
    headers: HeaderMap,
    Json(body): Json<CodeRequest>,
) -> Result<StatusCode> {
    let email = normalize_email(&body.email)?;
    let ip = client_ip(&app, peer, &headers);
    let code = auth::issue_code(&app, &email, &ip, None).await?;
    if app.admins.contains(&email) {
        // Sem esperar: a demora do envio também diria quem administra.
        tokio::spawn(async move {
            if let Err(error) = app.mailer.send_code(&email, &code).await {
                tracing::error!("falha ao enviar o código do painel: {error:?}");
            }
        });
    }
    Ok(StatusCode::NO_CONTENT)
}

#[derive(Deserialize)]
struct Login {
    email: String,
    code: String,
}

async fn login(State(app): State<App>, Json(body): Json<Login>) -> Result<Response> {
    let email = spend_code(&app, &body.email, &body.code).await?;
    if !app.admins.contains(&email) {
        return Err(Error::invalid("code_wrong", "Código errado ou vencido."));
    }
    let token = hex::encode(rand::rng().random::<[u8; 32]>());
    let mut tx = app.db.begin().await?;
    sqlx::query(
        "INSERT INTO admin_sessions (token_hash, email, expires_at)
         VALUES ($1, $2, now() + make_interval(hours => $3))",
    )
    .bind(hash_token(&token))
    .bind(&email)
    .bind(HOURS)
    .execute(&mut *tx)
    .await?;
    let admin = Admin { email };
    note(&mut tx, &admin, "login", None, None, "").await?;
    tx.commit().await?;
    let cookie = set_cookie(&token, HOURS * 60 * 60);
    Ok((
        [(SET_COOKIE, cookie)],
        Json(json!({ "email": admin.email })),
    )
        .into_response())
}

async fn logout(State(app): State<App>, _: Admin, headers: HeaderMap) -> Result<Response> {
    if let Some(token) = cookie(&headers) {
        sqlx::query("DELETE FROM admin_sessions WHERE token_hash = $1")
            .bind(hash_token(token))
            .execute(&app.db)
            .await?;
    }
    Ok((StatusCode::NO_CONTENT, [(SET_COOKIE, set_cookie("", 0))]).into_response())
}

async fn me(admin: Admin) -> Json<Value> {
    Json(json!({ "email": admin.email }))
}

/// Registra uma ação junto com ela, na mesma transação.
async fn note(
    db: &mut PgConnection,
    admin: &Admin,
    action: &str,
    user: Option<Uuid>,
    report: Option<Uuid>,
    text: &str,
) -> Result<()> {
    sqlx::query(
        "INSERT INTO admin_log (admin, action, user_id, report_id, note) VALUES ($1, $2, $3, $4, $5)",
    )
    .bind(&admin.email)
    .bind(action)
    .bind(user)
    .bind(report)
    .bind(text)
    .execute(db)
    .await?;
    Ok(())
}

// Visão geral

/// As sessões só guardam o último uso. O total do dia é anotado aos poucos, sem dizer quem.
pub async fn count_active(db: &PgPool) -> sqlx::Result<()> {
    sqlx::query(
        "INSERT INTO daily_stats (day, active)
         SELECT (now() AT TIME ZONE 'America/Sao_Paulo')::date, count(*) FROM sessions
         WHERE last_used_at >= date_trunc('day', now(), 'America/Sao_Paulo')
         ON CONFLICT (day) DO UPDATE SET active = greatest(daily_stats.active, excluded.active)",
    )
    .execute(db)
    .await?;
    Ok(())
}

pub async fn delete_expired(db: &PgPool) -> sqlx::Result<()> {
    for query in [
        "DELETE FROM admin_sessions WHERE expires_at < now()",
        "DELETE FROM admin_log WHERE created_at < now() - interval '1 year'",
    ] {
        sqlx::query(query).execute(db).await?;
    }
    Ok(())
}

#[derive(FromRow, Serialize)]
struct Totals {
    accounts: i64,
    new_week: i64,
    new_previous_week: i64,
    suspended: i64,
    active_day: i64,
    active_week: i64,
    active_month: i64,
    groups: i64,
    reports_open: i64,
    reports_child_safety: i64,
    storage: i64,
}

#[derive(FromRow, Serialize)]
struct Day {
    day: String,
    signups: i64,
    /// Vazio nos dias anteriores ao painel.
    active: Option<i32>,
}

#[derive(FromRow, Serialize)]
struct ReasonCount {
    reason: String,
    total: i64,
}

async fn overview(State(app): State<App>, _: Admin) -> Result<Json<Value>> {
    count_active(&app.db).await?;
    let totals: Totals = sqlx::query_as(
        "SELECT
            (SELECT count(*) FROM users WHERE email IS NOT NULL) AS accounts,
            (SELECT count(*) FROM users WHERE email IS NOT NULL AND created_at > now() - interval '7 days') AS new_week,
            (SELECT count(*) FROM users WHERE email IS NOT NULL
                AND created_at BETWEEN now() - interval '14 days' AND now() - interval '7 days') AS new_previous_week,
            (SELECT count(*) FROM users WHERE email IS NOT NULL AND suspended_at IS NOT NULL) AS suspended,
            (SELECT count(*) FROM sessions WHERE last_used_at > now() - interval '1 day') AS active_day,
            (SELECT count(*) FROM sessions WHERE last_used_at > now() - interval '7 days') AS active_week,
            (SELECT count(*) FROM sessions WHERE last_used_at > now() - interval '30 days') AS active_month,
            (SELECT count(*) FROM chats c WHERE pair_key IS NULL
                AND EXISTS (SELECT 1 FROM chat_members m WHERE m.chat_id = c.id)) AS groups,
            (SELECT count(*) FROM reports WHERE resolved_at IS NULL) AS reports_open,
            (SELECT count(*) FROM reports WHERE resolved_at IS NULL AND reason = 'child_safety') AS reports_child_safety,
            pg_database_size(current_database()) AS storage",
    )
    .fetch_one(&app.db)
    .await?;
    let days: Vec<Day> = sqlx::query_as(
        "SELECT to_char(d.day, 'YYYY-MM-DD') AS day, s.active,
                (SELECT count(*) FROM users u WHERE u.email IS NOT NULL
                    AND u.created_at >= d.day::timestamp AT TIME ZONE 'America/Sao_Paulo'
                    AND u.created_at < (d.day + 1)::timestamp AT TIME ZONE 'America/Sao_Paulo') AS signups
         FROM (SELECT (now() AT TIME ZONE 'America/Sao_Paulo')::date - n AS day
               FROM generate_series(0, 29) n) d
         LEFT JOIN daily_stats s ON s.day = d.day ORDER BY d.day",
    )
    .fetch_all(&app.db)
    .await?;
    let reasons: Vec<ReasonCount> = sqlx::query_as(
        "SELECT reason, count(*) AS total FROM reports
         WHERE created_at > now() - interval '30 days' GROUP BY reason ORDER BY total DESC, reason",
    )
    .fetch_all(&app.db)
    .await?;
    Ok(Json(json!({
        "totals": totals,
        "online": app.hub.online(),
        "days": days,
        "reasons": reasons,
    })))
}

// Contas

#[derive(Deserialize)]
struct Filter {
    #[serde(default)]
    q: String,
    #[serde(default)]
    status: String,
    #[serde(default)]
    page: u32,
}

impl Filter {
    fn offset(&self) -> i64 {
        i64::from(self.page.min(100_000)) * PAGE
    }

    /// Procura o texto como foi escrito: `%` e `_` não são curingas.
    fn pattern(&self) -> String {
        let text = self.q.trim().trim_start_matches('@');
        let text: String = text.chars().take(100).collect();
        format!(
            "%{}%",
            text.replace('\\', "\\\\")
                .replace('%', "\\%")
                .replace('_', "\\_")
        )
    }
}

fn page<T: Serialize>(items: Vec<T>, total: i64) -> Json<Value> {
    Json(json!({ "items": items, "total": total, "per_page": PAGE }))
}

#[derive(FromRow, Serialize)]
struct AccountRow {
    id: Uuid,
    name: Option<String>,
    username: Option<String>,
    email: Option<String>,
    created_at: i64,
    last_used_at: Option<i64>,
    device: Option<String>,
    suspended_at: Option<i64>,
    reports: i64,
}

const ACCOUNT: &str = "SELECT u.id, u.name, u.username, u.email,
        (extract(epoch FROM u.created_at) * 1000)::bigint AS created_at,
        (extract(epoch FROM s.last_used_at) * 1000)::bigint AS last_used_at,
        s.device,
        (extract(epoch FROM u.suspended_at) * 1000)::bigint AS suspended_at,
        (SELECT count(*) FROM reports r WHERE r.reported_id = u.id) AS reports
    FROM users u LEFT JOIN sessions s ON s.user_id = u.id";

const ACCOUNTS_WHERE: &str = "u.email IS NOT NULL
    AND (u.name ILIKE $1 OR u.username ILIKE $1 OR u.email ILIKE $1)
    AND CASE $2
        WHEN 'suspended' THEN u.suspended_at IS NOT NULL
        WHEN 'reported' THEN EXISTS (SELECT 1 FROM reports r WHERE r.reported_id = u.id)
        WHEN 'incomplete' THEN u.username IS NULL
        ELSE true END";

async fn accounts_page(
    State(app): State<App>,
    _: Admin,
    Query(filter): Query<Filter>,
) -> Result<Json<Value>> {
    let rows: Vec<AccountRow> = sqlx::query_as(&format!(
        "{ACCOUNT} WHERE {ACCOUNTS_WHERE} ORDER BY u.created_at DESC, u.id LIMIT {PAGE} OFFSET $3"
    ))
    .bind(filter.pattern())
    .bind(&filter.status)
    .bind(filter.offset())
    .fetch_all(&app.db)
    .await?;
    let total: i64 = sqlx::query_scalar(&format!(
        "SELECT count(*) FROM users u WHERE {ACCOUNTS_WHERE}"
    ))
    .bind(filter.pattern())
    .bind(&filter.status)
    .fetch_one(&app.db)
    .await?;
    Ok(page(rows, total))
}

fn no_account() -> Error {
    Error::not_found("no_account", "Essa conta não existe mais.")
}

#[derive(FromRow, Serialize)]
struct AccountDetails {
    terms: Option<String>,
    terms_at: Option<i64>,
    notifications: bool,
    chats: i64,
    groups: i64,
    moments: i64,
    blocked_by: i64,
    reports_made: i64,
    files_size: i64,
    backup_size: Option<i32>,
    backup_at: Option<i64>,
    birth_date: Option<String>,
    birth_checked_at: Option<i64>,
    /// Só se existe: o painel não mostra quem é.
    has_guardian: bool,
    wards: i64,
}

async fn account(State(app): State<App>, _: Admin, Path(id): Path<Uuid>) -> Result<Json<Value>> {
    let row: AccountRow = sqlx::query_as(&format!("{ACCOUNT} WHERE u.id = $1"))
        .bind(id)
        .fetch_optional(&app.db)
        .await?
        .ok_or_else(no_account)?;
    let details: AccountDetails = sqlx::query_as(
        "SELECT u.terms, (extract(epoch FROM u.terms_at) * 1000)::bigint AS terms_at,
            EXISTS (SELECT 1 FROM sessions WHERE user_id = u.id AND push_token IS NOT NULL) AS notifications,
            (SELECT count(*) FROM chat_members m JOIN chats c ON c.id = m.chat_id
                WHERE m.user_id = u.id AND c.pair_key IS NOT NULL) AS chats,
            (SELECT count(*) FROM chat_members m JOIN chats c ON c.id = m.chat_id
                WHERE m.user_id = u.id AND c.pair_key IS NULL) AS groups,
            (SELECT count(*) FROM moments WHERE owner_id = u.id) AS moments,
            (SELECT count(*) FROM blocks WHERE blocked_id = u.id) AS blocked_by,
            (SELECT count(*) FROM reports WHERE reporter_id = u.id) AS reports_made,
            (SELECT coalesce(sum(size), 0) FROM files WHERE sender_id = u.id) AS files_size,
            b.size AS backup_size, (extract(epoch FROM b.saved_at) * 1000)::bigint AS backup_at,
            to_char(u.birth_date, 'YYYY-MM-DD') AS birth_date,
            (extract(epoch FROM u.birth_checked_at) * 1000)::bigint AS birth_checked_at,
            u.guardian_id IS NOT NULL AS has_guardian,
            (SELECT count(*) FROM users w WHERE w.guardian_id = u.id) AS wards
         FROM users u LEFT JOIN backups b ON b.user_id = u.id WHERE u.id = $1",
    )
    .bind(id)
    .fetch_one(&app.db)
    .await?;
    let reports: Vec<ReportRow> = sqlx::query_as(&format!(
        "{REPORT} WHERE r.reported_id = $1 ORDER BY r.created_at DESC LIMIT 50"
    ))
    .bind(id)
    .fetch_all(&app.db)
    .await?;
    let log: Vec<LogRow> = sqlx::query_as(&format!(
        "{LOG} WHERE l.user_id = $1 ORDER BY l.id DESC LIMIT 50"
    ))
    .bind(id)
    .fetch_all(&app.db)
    .await?;
    Ok(Json(json!({
        "account": row,
        "online": app.hub.is_online(id),
        "details": details,
        "reports": reports,
        "log": log,
    })))
}

#[derive(Deserialize)]
struct Reason {
    #[serde(default)]
    note: String,
}

fn check_note(text: &str) -> Result<&str> {
    let text = text.trim();
    if text.chars().count() > MAX_NOTE {
        return Err(Error::invalid("note_too_long", "Anotação longa demais."));
    }
    Ok(text)
}

/// Trava a conta para a mudança. Falha se ela foi excluída.
async fn lock_account(db: &mut PgConnection, id: Uuid) -> Result<()> {
    sqlx::query("SELECT 1 FROM users WHERE id = $1 AND email IS NOT NULL FOR NO KEY UPDATE")
        .bind(id)
        .fetch_optional(db)
        .await?
        .ok_or_else(no_account)?;
    Ok(())
}

async fn act_on_account(
    State(app): State<App>,
    admin: Admin,
    Path((id, action)): Path<(Uuid, String)>,
    Json(body): Json<Reason>,
) -> Result<StatusCode> {
    let text = check_note(&body.note)?;
    let mut tx = app.db.begin().await?;
    lock_account(&mut tx, id).await?;
    match action.as_str() {
        "suspend" => accounts::set_suspended(&mut tx, id, true).await?,
        "reactivate" => accounts::set_suspended(&mut tx, id, false).await?,
        "disconnect" => accounts::disconnect(&mut tx, id).await?,
        _ => return Err(Error::not_found("no_action", "Essa ação não existe.")),
    }
    note(&mut tx, &admin, &action, Some(id), None, text).await?;
    tx.commit().await?;
    if action != "reactivate" {
        app.hub.close(id, None);
    }
    Ok(StatusCode::NO_CONTENT)
}

#[derive(Deserialize)]
struct Birth {
    /// AAAA-MM-DD. Vazio apaga a data e libera um novo documento.
    birth: Option<String>,
    #[serde(default)]
    note: String,
}

/// Revisão humana da idade. A data não vai para o registro, só o motivo.
async fn correct_birth(
    State(app): State<App>,
    admin: Admin,
    Path(id): Path<Uuid>,
    Json(body): Json<Birth>,
) -> Result<StatusCode> {
    let text = check_note(&body.note)?;
    if text.is_empty() {
        return Err(Error::invalid(
            "note_required",
            "Anote como a idade foi conferida.",
        ));
    }
    let mut tx = app.db.begin().await?;
    lock_account(&mut tx, id).await?;
    let released = age::correct(&mut tx, id, body.birth.as_deref()).await?;
    let action = if body.birth.is_some() {
        "birth_corrected"
    } else {
        "birth_cleared"
    };
    note(&mut tx, &admin, action, Some(id), None, text).await?;
    let guardian: Option<Uuid> = sqlx::query_scalar("SELECT guardian_id FROM users WHERE id = $1")
        .bind(id)
        .fetch_one(&mut *tx)
        .await?;
    tx.commit().await?;
    app.hub.send(id, &Event::Guardian);
    app.hub.send_all(&released, &Event::Guardian);
    if let Some(guardian) = guardian {
        app.hub.send(guardian, &Event::Guardian);
    }
    Ok(StatusCode::NO_CONTENT)
}

// Denúncias

#[derive(FromRow, Serialize)]
struct ReportRow {
    id: Uuid,
    reason: String,
    details: String,
    evidence: i32,
    created_at: i64,
    resolved_at: Option<i64>,
    resolved_by: Option<String>,
    outcome: Option<String>,
    note: String,
    reported_id: Uuid,
    reported_name: Option<String>,
    reported_username: Option<String>,
    reported_suspended: bool,
    /// A conta denunciada foi excluída pela própria pessoa.
    reported_gone: bool,
    /// Quantas denúncias essa pessoa já recebeu, contando esta.
    reported_total: i64,
    reporter_id: Option<Uuid>,
    reporter_name: Option<String>,
    reporter_username: Option<String>,
}

const REPORT: &str = "SELECT r.id, r.reason, r.details, jsonb_array_length(r.messages) AS evidence,
        (extract(epoch FROM r.created_at) * 1000)::bigint AS created_at,
        (extract(epoch FROM r.resolved_at) * 1000)::bigint AS resolved_at,
        r.resolved_by, r.outcome, r.note,
        r.reported_id, d.name AS reported_name, d.username AS reported_username,
        d.suspended_at IS NOT NULL AS reported_suspended, d.email IS NULL AS reported_gone,
        (SELECT count(*) FROM reports o WHERE o.reported_id = r.reported_id) AS reported_total,
        r.reporter_id, p.name AS reporter_name, p.username AS reporter_username
    FROM reports r JOIN users d ON d.id = r.reported_id LEFT JOIN users p ON p.id = r.reporter_id";

const REPORTS_WHERE: &str = "CASE $1
        WHEN 'open' THEN r.resolved_at IS NULL
        WHEN 'resolved' THEN r.resolved_at IS NOT NULL
        ELSE true END";

async fn reports_page(
    State(app): State<App>,
    _: Admin,
    Query(filter): Query<Filter>,
) -> Result<Json<Value>> {
    // Risco a criança vem antes de tudo enquanto estiver aberto.
    let rows: Vec<ReportRow> = sqlx::query_as(&format!(
        "{REPORT} WHERE {REPORTS_WHERE}
         ORDER BY (r.resolved_at IS NULL AND r.reason = 'child_safety') DESC,
             coalesce(r.resolved_at, r.created_at) DESC, r.id LIMIT {PAGE} OFFSET $2"
    ))
    .bind(&filter.status)
    .bind(filter.offset())
    .fetch_all(&app.db)
    .await?;
    let total: i64 = sqlx::query_scalar(&format!(
        "SELECT count(*) FROM reports r WHERE {REPORTS_WHERE}"
    ))
    .bind(&filter.status)
    .fetch_one(&app.db)
    .await?;
    Ok(page(rows, total))
}

fn no_report() -> Error {
    Error::not_found("no_report", "Essa denúncia não existe mais.")
}

async fn report(State(app): State<App>, _: Admin, Path(id): Path<Uuid>) -> Result<Json<Value>> {
    let row: ReportRow = sqlx::query_as(&format!("{REPORT} WHERE r.id = $1"))
        .bind(id)
        .fetch_optional(&app.db)
        .await?
        .ok_or_else(no_report)?;
    let messages: Value = sqlx::query_scalar("SELECT messages FROM reports WHERE id = $1")
        .bind(id)
        .fetch_one(&app.db)
        .await?;
    Ok(Json(json!({ "report": row, "messages": messages })))
}

#[derive(Clone, Copy, Deserialize)]
#[serde(rename_all = "snake_case")]
enum Outcome {
    Suspended,
    Dismissed,
}

#[derive(Deserialize)]
struct Resolution {
    outcome: Outcome,
    #[serde(default)]
    note: String,
}

async fn resolve(
    State(app): State<App>,
    admin: Admin,
    Path(id): Path<Uuid>,
    Json(body): Json<Resolution>,
) -> Result<StatusCode> {
    let text = check_note(&body.note)?;
    let (outcome, action) = match body.outcome {
        Outcome::Suspended => ("suspended", "report_suspended"),
        Outcome::Dismissed => ("dismissed", "report_dismissed"),
    };
    let mut tx = app.db.begin().await?;
    let user: Uuid = sqlx::query_scalar(
        "UPDATE reports SET resolved_at = now(), resolved_by = $2, outcome = $3, note = $4
         WHERE id = $1 AND resolved_at IS NULL RETURNING reported_id",
    )
    .bind(id)
    .bind(&admin.email)
    .bind(outcome)
    .bind(text)
    .fetch_optional(&mut *tx)
    .await?
    .ok_or_else(|| Error::conflict("report_done", "Essa denúncia já foi resolvida."))?;
    let suspend = matches!(body.outcome, Outcome::Suspended);
    if suspend {
        lock_account(&mut tx, user).await?;
        accounts::set_suspended(&mut tx, user, true).await?;
    }
    note(&mut tx, &admin, action, Some(user), Some(id), text).await?;
    tx.commit().await?;
    if suspend {
        app.hub.close(user, None);
    }
    Ok(StatusCode::NO_CONTENT)
}

/// Volta para a fila. A suspensão, se houve, continua até alguém reativar a conta.
async fn reopen(
    State(app): State<App>,
    admin: Admin,
    Path(id): Path<Uuid>,
    Json(_): Json<Value>,
) -> Result<StatusCode> {
    let mut tx = app.db.begin().await?;
    let user: Uuid = sqlx::query_scalar(
        "UPDATE reports SET resolved_at = NULL, resolved_by = NULL, outcome = NULL
         WHERE id = $1 AND resolved_at IS NOT NULL RETURNING reported_id",
    )
    .bind(id)
    .fetch_optional(&mut *tx)
    .await?
    .ok_or_else(no_report)?;
    note(&mut tx, &admin, "report_reopened", Some(user), Some(id), "").await?;
    tx.commit().await?;
    Ok(StatusCode::NO_CONTENT)
}

// Registro e sistema

#[derive(FromRow, Serialize)]
struct LogRow {
    id: i64,
    admin: String,
    action: String,
    note: String,
    created_at: i64,
    user_id: Option<Uuid>,
    user_name: Option<String>,
    user_username: Option<String>,
    report_id: Option<Uuid>,
}

const LOG: &str = "SELECT l.id, l.admin, l.action, l.note, l.user_id, l.report_id,
        (extract(epoch FROM l.created_at) * 1000)::bigint AS created_at,
        u.name AS user_name, u.username AS user_username
    FROM admin_log l LEFT JOIN users u ON u.id = l.user_id";

async fn log_page(
    State(app): State<App>,
    _: Admin,
    Query(filter): Query<Filter>,
) -> Result<Json<Value>> {
    let rows: Vec<LogRow> =
        sqlx::query_as(&format!("{LOG} ORDER BY l.id DESC LIMIT {PAGE} OFFSET $1"))
            .bind(filter.offset())
            .fetch_all(&app.db)
            .await?;
    let total: i64 = sqlx::query_scalar("SELECT count(*) FROM admin_log")
        .fetch_one(&app.db)
        .await?;
    Ok(page(rows, total))
}

#[derive(FromRow, Serialize)]
struct Storage {
    files: i64,
    files_size: i64,
    moments: i64,
    moments_size: i64,
    backups: i64,
    backups_size: i64,
    waiting: i64,
    database: i64,
}

async fn system(State(app): State<App>, _: Admin) -> Result<Json<Value>> {
    let storage: Storage = sqlx::query_as(
        "SELECT
            (SELECT count(*) FROM files) AS files,
            (SELECT coalesce(sum(size), 0) FROM files) AS files_size,
            (SELECT count(*) FROM moments) AS moments,
            (SELECT coalesce(sum(octet_length(data)), 0) FROM moments) AS moments_size,
            (SELECT count(*) FROM backups) AS backups,
            (SELECT coalesce(sum(size), 0) FROM backups) AS backups_size,
            (SELECT count(*) FROM envelopes) AS waiting,
            pg_database_size(current_database()) AS database",
    )
    .fetch_one(&app.db)
    .await?;
    Ok(Json(json!({
        "storage": storage,
        "online": app.hub.online(),
        "uptime": app.started.elapsed().as_secs(),
        "admins": &app.admins[..],
        "services": {
            "notifications": !matches!(app.pusher, Pusher::Off),
            "calls": app.turn.is_some(),
            "gifs": app.gifs.is_some(),
            // A conta de revisão só deve existir enquanto a loja analisa o app.
            "review": app.review.is_some(),
        },
    })))
}
