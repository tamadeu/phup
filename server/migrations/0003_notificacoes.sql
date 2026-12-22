-- Endereço do aparelho no Firebase, para acordá-lo quando chega mensagem.
ALTER TABLE sessions ADD COLUMN push_token text;
CREATE INDEX sessions_push_token ON sessions (push_token);
