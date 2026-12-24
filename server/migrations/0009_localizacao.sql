-- A última posição de quem compartilha a localização em tempo real, cifrada no aparelho.
-- Cada atualização substitui a anterior, então o caminho percorrido não fica guardado.
CREATE TABLE positions (
    id         uuid PRIMARY KEY,
    chat_id    uuid NOT NULL REFERENCES chats ON DELETE CASCADE,
    sender_id  uuid NOT NULL REFERENCES users ON DELETE CASCADE,
    payload    bytea NOT NULL,
    expires_at timestamptz NOT NULL
);
CREATE INDEX positions_chat ON positions (chat_id);
CREATE INDEX positions_sender ON positions (sender_id);
CREATE INDEX positions_expires ON positions (expires_at);
