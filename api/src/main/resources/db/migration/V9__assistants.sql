CREATE TABLE api_tokens (
    id           uuid         PRIMARY KEY,
    user_id      uuid         NOT NULL REFERENCES users (id),
    name         varchar(60)  NOT NULL,
    scopes       text[]       NOT NULL DEFAULT ARRAY['read'],
    token_hash   char(64)     NOT NULL UNIQUE,
    created_at   timestamptz  NOT NULL,
    expires_at   timestamptz  NOT NULL,
    last_used_at timestamptz,
    revoked_at   timestamptz,
    CONSTRAINT chk_api_tokens_scopes CHECK (scopes = ARRAY['read'])
);
CREATE INDEX idx_api_tokens_user ON api_tokens (user_id);

CREATE TABLE oauth_grants (
    id           uuid         PRIMARY KEY,
    user_id      uuid         NOT NULL REFERENCES users (id),
    client_id    text         NOT NULL,
    client_name  text         NOT NULL,
    redirect_uri text         NOT NULL,
    resource     text         NOT NULL,
    scopes       text[]       NOT NULL DEFAULT ARRAY['read'],
    created_at   timestamptz  NOT NULL,
    last_used_at timestamptz,
    revoked_at   timestamptz,
    CONSTRAINT chk_oauth_grants_scopes CHECK (scopes = ARRAY['read'])
);
CREATE INDEX idx_oauth_grants_user ON oauth_grants (user_id);

CREATE TABLE oauth_tokens (
    id           uuid         PRIMARY KEY,
    grant_id     uuid         NOT NULL REFERENCES oauth_grants (id) ON DELETE CASCADE,
    parent_id    uuid,
    kind         varchar(8)   NOT NULL,
    token_hash   char(64)     NOT NULL UNIQUE,
    created_at   timestamptz  NOT NULL,
    expires_at   timestamptz  NOT NULL,
    spent_at     timestamptz,
    UNIQUE (grant_id, id),
    CONSTRAINT fk_oauth_tokens_parent FOREIGN KEY (grant_id, parent_id)
        REFERENCES oauth_tokens (grant_id, id) ON DELETE SET NULL (parent_id),
    CONSTRAINT chk_oauth_tokens_kind CHECK (kind IN ('ACCESS', 'REFRESH')),
    CONSTRAINT chk_oauth_tokens_spent CHECK (spent_at IS NULL OR kind = 'REFRESH')
);
CREATE INDEX idx_oauth_tokens_parent ON oauth_tokens (grant_id, parent_id);
