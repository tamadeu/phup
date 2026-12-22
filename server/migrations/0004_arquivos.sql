-- Fotos e áudios, cifrados no aparelho. Ficam aqui só até a outra pessoa baixar.
CREATE TABLE files (
    id         uuid PRIMARY KEY,
    chat_id    uuid NOT NULL REFERENCES chats ON DELETE CASCADE,
    sender_id  uuid NOT NULL REFERENCES users ON DELETE CASCADE,
    size       int NOT NULL,
    data       bytea NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now()
);
-- Já vem cifrado: tentar comprimir só gastaria processamento.
ALTER TABLE files ALTER COLUMN data SET STORAGE EXTERNAL;
CREATE INDEX files_sender ON files (sender_id);
CREATE INDEX files_created ON files (created_at);
