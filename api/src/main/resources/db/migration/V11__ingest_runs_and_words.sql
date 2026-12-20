ALTER TABLE api_tokens
    DROP CONSTRAINT chk_api_tokens_scopes,
    ADD CONSTRAINT chk_api_tokens_scopes CHECK (
        cardinality(scopes) >= 1
        AND cardinality(scopes) <= 3
        AND scopes <@ ARRAY['read', 'runs:write', 'words:write']::text[]
    );

ALTER TABLE milestones
    ADD COLUMN target_words integer,
    ADD CONSTRAINT chk_milestones_target_words CHECK (target_words BETWEEN 1 AND 1000000);

CREATE TABLE experiment_runs (
    id                uuid         PRIMARY KEY,
    user_id           uuid         NOT NULL REFERENCES users (id),
    project_id        uuid         REFERENCES projects (id),
    task_id           uuid         REFERENCES tasks (id),
    name              varchar(120) NOT NULL,
    status            varchar(16)  NOT NULL,
    started_at        timestamptz  NOT NULL,
    finished_at       timestamptz,
    last_heartbeat_at timestamptz,
    host              varchar(60),
    note              varchar(500),
    metrics           jsonb        NOT NULL DEFAULT '{}'::jsonb,
    version           bigint       NOT NULL DEFAULT 0,
    deleted_at        timestamptz,
    created_at        timestamptz  NOT NULL DEFAULT now(),
    updated_at        timestamptz  NOT NULL DEFAULT now(),
    CONSTRAINT chk_experiment_runs_status CHECK (status IN ('RUNNING', 'SUCCEEDED', 'FAILED', 'LOST')),
    CONSTRAINT chk_experiment_runs_finished CHECK (
        (status = 'RUNNING' AND finished_at IS NULL)
        OR (status IN ('SUCCEEDED', 'FAILED', 'LOST') AND finished_at IS NOT NULL)
    ),
    CONSTRAINT chk_experiment_runs_time_order CHECK (finished_at IS NULL OR finished_at >= started_at),
    CONSTRAINT chk_experiment_runs_metrics_object CHECK (jsonb_typeof(metrics) = 'object'),
    CONSTRAINT chk_experiment_runs_version CHECK (version >= 0)
);
CREATE INDEX idx_experiment_runs_user_started
    ON experiment_runs (user_id, started_at DESC, id DESC)
    WHERE deleted_at IS NULL;
CREATE INDEX idx_experiment_runs_user_finished
    ON experiment_runs (user_id, finished_at DESC, id DESC)
    WHERE deleted_at IS NULL AND finished_at IS NOT NULL;
CREATE INDEX idx_experiment_runs_running
    ON experiment_runs (status, last_heartbeat_at, started_at)
    WHERE deleted_at IS NULL AND status = 'RUNNING';

CREATE TABLE word_counts (
    id            uuid        PRIMARY KEY,
    user_id       uuid        NOT NULL REFERENCES users (id),
    project_id    uuid        NOT NULL REFERENCES projects (id),
    counted_at    timestamptz NOT NULL,
    minute_bucket timestamptz NOT NULL,
    words         integer     NOT NULL,
    source        varchar(60),
    created_at    timestamptz NOT NULL DEFAULT now(),
    updated_at    timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT uq_word_counts_project_minute UNIQUE (project_id, minute_bucket),
    CONSTRAINT chk_word_counts_words CHECK (words BETWEEN 0 AND 10000000)
);
CREATE INDEX idx_word_counts_user_project_counted
    ON word_counts (user_id, project_id, counted_at DESC);
