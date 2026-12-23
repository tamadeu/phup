-- Uma cópia do histórico por pessoa, cifrada no aparelho com uma senha que não chega aqui.
CREATE TABLE backups (
    user_id  uuid PRIMARY KEY REFERENCES users ON DELETE CASCADE,
    data     bytea NOT NULL,
    size     int NOT NULL,
    saved_at timestamptz NOT NULL DEFAULT now()
);
ALTER TABLE backups ALTER COLUMN data SET STORAGE EXTERNAL;
