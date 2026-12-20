CREATE EXTENSION IF NOT EXISTS citext;

CREATE TABLE users (
    id            uuid         PRIMARY KEY,
    email         citext       NOT NULL,
    password_hash text         NOT NULL,
    display_name  varchar(80)  NOT NULL,
    role          varchar(20)  NOT NULL DEFAULT 'USER',
    created_at    timestamptz  NOT NULL DEFAULT now(),
    updated_at    timestamptz  NOT NULL DEFAULT now(),
    CONSTRAINT chk_users_role CHECK (role IN ('USER', 'ADMIN'))
);
CREATE UNIQUE INDEX idx_users_email ON users (email);
