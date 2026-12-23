-- Grupos são conversas sem par: o servidor conhece os participantes, mas não o nome,
-- que viaja cifrado junto com as mensagens.
ALTER TABLE chats ALTER COLUMN pair_key DROP NOT NULL;

ALTER TABLE chat_members
    ADD COLUMN admin boolean NOT NULL DEFAULT false,
    ADD COLUMN joined_at timestamptz NOT NULL DEFAULT now(),
    -- Último envelope da conversa quando a pessoa entrou.
    ADD COLUMN joined_id bigint NOT NULL DEFAULT 0,
    -- Até aqui, nada é para o aparelho atual: foi cifrado antes de ele existir.
    ADD COLUMN skipped_id bigint NOT NULL DEFAULT 0;

-- Quem ainda não baixou o arquivo. Ele é apagado quando a lista esvazia.
ALTER TABLE files ADD COLUMN waiting uuid[] NOT NULL DEFAULT '{}';
UPDATE files f SET waiting = ARRAY(
    SELECT user_id FROM chat_members m WHERE m.chat_id = f.chat_id AND m.user_id <> f.sender_id
);
