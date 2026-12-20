CREATE TABLE user_settings (
    user_id             uuid         PRIMARY KEY,
    focus_minutes       integer      NOT NULL DEFAULT 25,
    short_break_minutes integer      NOT NULL DEFAULT 5,
    long_break_minutes  integer      NOT NULL DEFAULT 15,
    long_break_every    integer      NOT NULL DEFAULT 4,
    weekly_goal_hours   integer      NOT NULL DEFAULT 10,
    time_zone           varchar(100) NOT NULL DEFAULT 'Europe/Istanbul',
    created_at          timestamptz  NOT NULL DEFAULT now(),
    updated_at          timestamptz  NOT NULL DEFAULT now(),
    CONSTRAINT fk_user_settings_users FOREIGN KEY (user_id) REFERENCES users (id),
    CONSTRAINT chk_user_settings_focus_minutes CHECK (focus_minutes BETWEEN 1 AND 180),
    CONSTRAINT chk_user_settings_short_break_minutes CHECK (short_break_minutes BETWEEN 1 AND 60),
    CONSTRAINT chk_user_settings_long_break_minutes CHECK (long_break_minutes BETWEEN 1 AND 120),
    CONSTRAINT chk_user_settings_long_break_every CHECK (long_break_every BETWEEN 1 AND 12),
    CONSTRAINT chk_user_settings_weekly_goal_hours CHECK (weekly_goal_hours BETWEEN 1 AND 168)
);

CREATE TABLE projects (
    id                uuid         PRIMARY KEY,
    user_id           uuid         NOT NULL,
    name              varchar(120) NOT NULL,
    color             varchar(7)   NOT NULL,
    archived          boolean      NOT NULL DEFAULT false,
    version           bigint       NOT NULL DEFAULT 0,
    deleted_at        timestamptz,
    client_updated_at timestamptz,
    created_at        timestamptz  NOT NULL DEFAULT now(),
    updated_at        timestamptz  NOT NULL DEFAULT now(),
    CONSTRAINT fk_projects_users FOREIGN KEY (user_id) REFERENCES users (id),
    CONSTRAINT chk_projects_color CHECK (color ~ '^#[0-9A-Fa-f]{6}$'),
    CONSTRAINT chk_projects_version CHECK (version >= 0)
);
CREATE INDEX idx_projects_user_id ON projects (user_id);

CREATE TABLE tasks (
    id                uuid         PRIMARY KEY,
    user_id           uuid         NOT NULL,
    project_id        uuid,
    title             varchar(200) NOT NULL,
    notes             text,
    status            varchar(20)  NOT NULL,
    next_step         text,
    link              text,
    due_on            date,
    focus_minutes     integer,
    resume_note       text,
    return_link       text,
    completed_at      timestamptz,
    version           bigint       NOT NULL DEFAULT 0,
    deleted_at        timestamptz,
    client_updated_at timestamptz,
    created_at        timestamptz  NOT NULL DEFAULT now(),
    updated_at        timestamptz  NOT NULL DEFAULT now(),
    CONSTRAINT fk_tasks_users FOREIGN KEY (user_id) REFERENCES users (id),
    CONSTRAINT fk_tasks_projects FOREIGN KEY (project_id) REFERENCES projects (id),
    CONSTRAINT chk_tasks_status CHECK (status IN ('INBOX', 'TODO', 'DOING', 'DONE', 'DROPPED')),
    CONSTRAINT chk_tasks_completed_at CHECK ((status = 'DONE') = (completed_at IS NOT NULL)),
    CONSTRAINT chk_tasks_focus_minutes CHECK (focus_minutes BETWEEN 1 AND 180),
    CONSTRAINT chk_tasks_version CHECK (version >= 0)
);
CREATE INDEX idx_tasks_user_id_status ON tasks (user_id, status);
CREATE INDEX idx_tasks_project_id ON tasks (project_id);

CREATE TABLE day_plan_items (
    id                uuid        PRIMARY KEY,
    user_id           uuid        NOT NULL,
    date              date        NOT NULL,
    task_id           uuid        NOT NULL,
    position          integer     NOT NULL,
    version           bigint      NOT NULL DEFAULT 0,
    deleted_at        timestamptz,
    client_updated_at timestamptz,
    created_at        timestamptz NOT NULL DEFAULT now(),
    updated_at        timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT fk_day_plan_items_users FOREIGN KEY (user_id) REFERENCES users (id),
    CONSTRAINT fk_day_plan_items_tasks FOREIGN KEY (task_id) REFERENCES tasks (id),
    CONSTRAINT uq_day_plan_items_user_id_date_task_id UNIQUE (user_id, date, task_id),
    CONSTRAINT chk_day_plan_items_position CHECK (position >= 0),
    CONSTRAINT chk_day_plan_items_version CHECK (version >= 0)
);
CREATE INDEX idx_day_plan_items_task_id ON day_plan_items (task_id);
