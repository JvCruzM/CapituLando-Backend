-- Compartilhado pelo Spring e pela API mobile.
-- O cadastro publico sempre usa AUTHOR; ADMIN exige atribuicao administrativa.
ALTER TABLE users
    ADD COLUMN role VARCHAR(20) NOT NULL DEFAULT 'AUTHOR',
    ADD COLUMN is_active BOOLEAN NOT NULL DEFAULT TRUE,
    ADD CONSTRAINT users_role_check CHECK (role IN ('AUTHOR', 'ADMIN'));

-- Uma linha representa uma sessao de login e a familia dos seus refresh tokens.
CREATE TABLE refresh_sessions (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    token_version INTEGER NOT NULL,
    user_agent TEXT,
    ip_address VARCHAR(45),
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    expires_at TIMESTAMPTZ NOT NULL,
    revoked_at TIMESTAMPTZ,
    CONSTRAINT refresh_sessions_token_version_check CHECK (token_version >= 0),
    CONSTRAINT refresh_sessions_expiry_check CHECK (expires_at > created_at)
);

CREATE INDEX refresh_sessions_user_id_idx ON refresh_sessions(user_id);
CREATE INDEX refresh_sessions_expires_at_idx ON refresh_sessions(expires_at);

-- Tokens antigos permanecem registrados para detectar reutilizacao apos rotacao.
-- Armazene SHA-256 hexadecimal do token opaco, nunca o token em texto puro.
CREATE TABLE refresh_tokens (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    session_id UUID NOT NULL REFERENCES refresh_sessions(id) ON DELETE CASCADE,
    token_hash VARCHAR(64) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    expires_at TIMESTAMPTZ NOT NULL,
    consumed_at TIMESTAMPTZ,
    revoked_at TIMESTAMPTZ,
    replaced_by_id UUID,
    CONSTRAINT refresh_tokens_hash_key UNIQUE (token_hash),
    CONSTRAINT refresh_tokens_session_id_id_key UNIQUE (session_id, id),
    CONSTRAINT refresh_tokens_hash_check CHECK (token_hash ~ '^[0-9a-f]{64}$'),
    CONSTRAINT refresh_tokens_expiry_check CHECK (expires_at > created_at),
    CONSTRAINT refresh_tokens_replacement_check CHECK (
        replaced_by_id IS NULL OR (replaced_by_id <> id AND consumed_at IS NOT NULL)
    ),
    CONSTRAINT refresh_tokens_replacement_fkey
        FOREIGN KEY (session_id, replaced_by_id)
        REFERENCES refresh_tokens(session_id, id)
);

CREATE INDEX refresh_tokens_expires_at_idx ON refresh_tokens(expires_at);
