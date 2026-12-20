CREATE TABLE invites (
    id          uuid        PRIMARY KEY,
    code_hash   char(64)    NOT NULL,
    created_by  uuid        NOT NULL,
    email       citext,
    expires_at  timestamptz NOT NULL,
    accepted_at timestamptz,
    accepted_by uuid,
    revoked_at  timestamptz,
    created_at  timestamptz NOT NULL DEFAULT now(),
    updated_at  timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT fk_invites_created_by  FOREIGN KEY (created_by)  REFERENCES users (id),
    CONSTRAINT fk_invites_accepted_by FOREIGN KEY (accepted_by) REFERENCES users (id),
    CONSTRAINT chk_invites_acceptance CHECK ((accepted_at IS NULL) = (accepted_by IS NULL)),
    CONSTRAINT chk_invites_revocation CHECK (revoked_at IS NULL OR accepted_at IS NULL)
);
CREATE UNIQUE INDEX idx_invites_code ON invites (code_hash);
CREATE INDEX idx_invites_created_by ON invites (created_by);
CREATE INDEX idx_invites_accepted_by ON invites (accepted_by);
