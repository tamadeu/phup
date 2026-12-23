-- Fotos que somem em 24 horas, cifradas no aparelho. A chave de cada uma vai por mensagem,
-- só para quem pode ver: aqui ninguém sabe quem são.
CREATE TABLE moments (
    id         uuid PRIMARY KEY,
    owner_id   uuid NOT NULL REFERENCES users ON DELETE CASCADE,
    data       bytea NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now()
);
ALTER TABLE moments ALTER COLUMN data SET STORAGE EXTERNAL;
CREATE INDEX moments_owner ON moments (owner_id);
CREATE INDEX moments_created ON moments (created_at);
