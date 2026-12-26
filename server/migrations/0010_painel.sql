-- Painel de administração. A lista de quem entra fica na configuração do servidor, não aqui.
CREATE TABLE admin_sessions (
    token_hash text PRIMARY KEY,
    email      text NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    expires_at timestamptz NOT NULL
);

ALTER TABLE reports
    ADD COLUMN resolved_at timestamptz,
    ADD COLUMN resolved_by text,
    ADD COLUMN outcome text CHECK (outcome IN ('suspended', 'dismissed')),
    ADD COLUMN note text NOT NULL DEFAULT '';
CREATE INDEX reports_reported ON reports (reported_id);

-- O que cada administrador fez, e quando.
CREATE TABLE admin_log (
    id         bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    admin      text NOT NULL,
    action     text NOT NULL,
    user_id    uuid REFERENCES users ON DELETE SET NULL,
    report_id  uuid,
    note       text NOT NULL DEFAULT '',
    created_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX admin_log_user ON admin_log (user_id);

-- Só o total de cada dia, sem dizer quem.
CREATE TABLE daily_stats (
    day    date PRIMARY KEY,
    active int NOT NULL
);
CREATE INDEX users_created ON users (created_at);
