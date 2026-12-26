-- Quem tem menos de 16 anos só conversa com um guardião vinculado. Dos 16 aos 18, o vínculo é opcional.
-- Sem data de nascimento, a idade não foi verificada e nada muda para a conta.
ALTER TABLE users
    ADD COLUMN birth_date date,
    ADD COLUMN guardian_id uuid REFERENCES users ON DELETE SET NULL,
    -- Quando o guardião declarou ser o responsável legal.
    ADD COLUMN guardian_since timestamptz;
CREATE INDEX users_guardian ON users (guardian_id);

-- Código que o adolescente mostra ao guardião.
CREATE TABLE guardian_codes (
    minor_id   uuid PRIMARY KEY REFERENCES users ON DELETE CASCADE,
    code_hash  text NOT NULL UNIQUE,
    expires_at timestamptz NOT NULL
);

-- Contatos e grupos do adolescente, com a decisão do guardião.
CREATE TABLE approvals (
    id         uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    minor_id   uuid NOT NULL REFERENCES users ON DELETE CASCADE,
    -- Um dos dois: a pessoa ou o grupo.
    peer_id    uuid REFERENCES users ON DELETE CASCADE,
    chat_id    uuid REFERENCES chats ON DELETE CASCADE,
    asked_by   uuid REFERENCES users ON DELETE SET NULL,
    status     text NOT NULL DEFAULT 'pending' CHECK (status IN ('pending', 'approved', 'refused')),
    created_at timestamptz NOT NULL DEFAULT now(),
    CHECK (num_nonnulls(peer_id, chat_id) = 1),
    UNIQUE (minor_id, peer_id),
    UNIQUE (minor_id, chat_id)
);
CREATE INDEX approvals_peer ON approvals (peer_id);
CREATE INDEX approvals_chat ON approvals (chat_id);

-- Quando a data de nascimento foi lida do documento. A imagem não é guardada.
ALTER TABLE users ADD COLUMN birth_checked_at timestamptz;

-- Cada leitura é paga. Limita as tentativas de cada pessoa.
CREATE TABLE document_checks (
    id         uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id    uuid NOT NULL REFERENCES users ON DELETE CASCADE,
    created_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX document_checks_user ON document_checks (user_id, created_at);
