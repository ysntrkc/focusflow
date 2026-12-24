-- Where a phone gets its messages, one per signed-in device: the session family is that device's
-- sign-in, so ending the session also ends the messages.
CREATE TABLE push_registrations (
    family_id       uuid         PRIMARY KEY,
    user_id         uuid         NOT NULL REFERENCES users (id),
    installation_id varchar(200) NOT NULL UNIQUE,
    updated_at      timestamptz  NOT NULL
);
CREATE INDEX idx_push_registrations_user ON push_registrations (user_id);
