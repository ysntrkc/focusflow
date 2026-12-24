-- Existing grants and tokens keep exactly the scopes they were approved with.
ALTER TABLE oauth_grants
    DROP CONSTRAINT chk_oauth_grants_scopes,
    ADD CONSTRAINT chk_oauth_grants_scopes CHECK (
        scopes = ARRAY['read'] OR scopes = ARRAY['read', 'tasks:write']
    );

ALTER TABLE api_tokens
    DROP CONSTRAINT chk_api_tokens_scopes,
    ADD CONSTRAINT chk_api_tokens_scopes CHECK (
        cardinality(scopes) >= 1
        AND cardinality(scopes) <= 4
        AND scopes <@ ARRAY['read', 'tasks:write', 'runs:write', 'words:write']::text[]
        AND (NOT scopes @> ARRAY['tasks:write'] OR scopes @> ARRAY['read'])
    );

-- A task change an assistant proposed. Saving applies it at most once.
CREATE TABLE assistant_previews (
    id           uuid        PRIMARY KEY,
    user_id      uuid        NOT NULL REFERENCES users (id),
    tool         varchar(40) NOT NULL,
    task_id      uuid        NOT NULL,
    task_version bigint,
    arguments    jsonb       NOT NULL,
    summary      text        NOT NULL,
    created_at   timestamptz NOT NULL,
    expires_at   timestamptz NOT NULL,
    applied_at   timestamptz
);
CREATE INDEX idx_assistant_previews_user ON assistant_previews (user_id, created_at);
