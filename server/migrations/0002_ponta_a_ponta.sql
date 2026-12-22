-- O servidor deixa de conhecer o conteúdo: vira uma fila de envelopes cifrados,
-- apagados quando chegam ao aparelho de destino.
DROP TABLE messages;

-- Cada conta fica em um aparelho por vez, e cada sessão é um aparelho.
DELETE FROM sessions s USING sessions newer
WHERE newer.user_id = s.user_id AND (newer.created_at, newer.id) > (s.created_at, s.id);
CREATE UNIQUE INDEX sessions_one_per_user ON sessions (user_id);
DROP INDEX sessions_user;

-- Chaves públicas que o aparelho deixa para quem quiser abrir uma conversa.
CREATE TABLE key_packages (
    id          bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    session_id  uuid NOT NULL REFERENCES sessions ON DELETE CASCADE,
    -- O pacote de reserva não é gasto: atende quando os outros acabam.
    last_resort boolean NOT NULL,
    data        bytea NOT NULL
);
CREATE INDEX key_packages_session ON key_packages (session_id, last_resort, id);

ALTER TABLE chats
    -- Aumenta a cada grupo de criptografia novo e a cada troca de aparelho.
    ADD COLUMN generation int NOT NULL DEFAULT 0,
    -- Falso até os aparelhos atuais terem um grupo em comum.
    ADD COLUMN ready boolean NOT NULL DEFAULT false,
    ADD COLUMN group_client_id uuid,
    ADD COLUMN last_id bigint NOT NULL DEFAULT 0;
UPDATE chat_members SET delivered_id = 0, read_id = 0;

CREATE TABLE envelopes (
    id         bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    chat_id    uuid NOT NULL REFERENCES chats ON DELETE CASCADE,
    sender_id  uuid NOT NULL REFERENCES users ON DELETE CASCADE,
    client_id  uuid NOT NULL,
    kind       text NOT NULL CHECK (kind IN ('welcome', 'message')),
    generation int NOT NULL,
    payload    bytea NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE (chat_id, client_id)
);
CREATE INDEX envelopes_chat ON envelopes (chat_id, id);
