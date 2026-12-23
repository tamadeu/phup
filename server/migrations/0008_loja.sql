-- Uma conta excluída vira só um id, para as conversas dos outros não se quebrarem.
ALTER TABLE users
    ALTER COLUMN email DROP NOT NULL,
    ADD COLUMN suspended_at timestamptz,
    -- Versão dos termos aceita ao entrar, e quando.
    ADD COLUMN terms text,
    ADD COLUMN terms_at timestamptz;

-- Quem foi suspenso não volta excluindo a conta. Guarda só um código derivado do e-mail.
CREATE TABLE suspended_emails (
    email_hash text PRIMARY KEY,
    created_at timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE blocks (
    user_id    uuid NOT NULL REFERENCES users ON DELETE CASCADE,
    blocked_id uuid NOT NULL REFERENCES users ON DELETE CASCADE,
    created_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (user_id, blocked_id)
);

-- O servidor não lê conversas: de uma denúncia, só conhece o que a pessoa escolheu mostrar.
CREATE TABLE reports (
    id          uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    reporter_id uuid REFERENCES users ON DELETE SET NULL,
    reported_id uuid NOT NULL REFERENCES users ON DELETE CASCADE,
    chat_id     uuid,
    reason      text NOT NULL,
    details     text NOT NULL,
    messages    jsonb NOT NULL,
    created_at  timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX reports_reporter ON reports (reporter_id, created_at);
CREATE INDEX reports_created ON reports (created_at);
