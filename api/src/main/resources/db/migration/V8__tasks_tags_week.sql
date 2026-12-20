ALTER TABLE tasks DROP CONSTRAINT chk_tasks_status;
ALTER TABLE tasks
    ADD CONSTRAINT chk_tasks_status CHECK (status IN ('INBOX', 'TODO', 'DOING', 'WAITING', 'DONE', 'DROPPED')),
    ADD COLUMN waiting_on varchar(200),
    ADD COLUMN follow_up_on date,
    ADD COLUMN checklist jsonb NOT NULL DEFAULT '[]'::jsonb,
    ADD CONSTRAINT chk_tasks_checklist CHECK (jsonb_typeof(checklist) = 'array' AND jsonb_array_length(checklist) <= 50);

CREATE TABLE tags (
    id                uuid        PRIMARY KEY,
    user_id           uuid        NOT NULL,
    name              varchar(40) NOT NULL,
    color             varchar(7)  NOT NULL,
    version           bigint      NOT NULL DEFAULT 0,
    deleted_at        timestamptz,
    client_updated_at timestamptz,
    created_at        timestamptz NOT NULL DEFAULT now(),
    updated_at        timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT fk_tags_users FOREIGN KEY (user_id) REFERENCES users (id),
    CONSTRAINT chk_tags_color CHECK (color ~ '^#[0-9A-Fa-f]{6}$'),
    CONSTRAINT chk_tags_version CHECK (version >= 0)
);
CREATE UNIQUE INDEX idx_tags_active_user_name ON tags (user_id, name) WHERE deleted_at IS NULL;

CREATE TABLE task_tags (
    task_id uuid NOT NULL REFERENCES tasks (id),
    tag_id  uuid NOT NULL REFERENCES tags (id),
    PRIMARY KEY (task_id, tag_id)
);
CREATE INDEX idx_task_tags_tag_id ON task_tags (tag_id, task_id);

INSERT INTO tags (id, user_id, name, color)
SELECT uuidv7(), users.id, defaults.name, defaults.color
FROM users
CROSS JOIN (VALUES
    ('Yazım', '#3D3A8C'),
    ('Deney', '#C2486F'),
    ('Okuma', '#8C5A2E'),
    ('Kod',   '#9C98F0'),
    ('İdari', '#5B5E72')
) AS defaults(name, color);
