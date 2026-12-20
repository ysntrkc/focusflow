CREATE TABLE milestones (
    id                uuid         PRIMARY KEY,
    user_id           uuid         NOT NULL,
    project_id        uuid         NOT NULL,
    title             varchar(120) NOT NULL,
    due_on            date         NOT NULL,
    estimate_hours    integer,
    done_at           timestamptz,
    version           bigint       NOT NULL DEFAULT 0,
    deleted_at        timestamptz,
    client_updated_at timestamptz,
    created_at        timestamptz  NOT NULL DEFAULT now(),
    updated_at        timestamptz  NOT NULL DEFAULT now(),
    CONSTRAINT fk_milestones_users FOREIGN KEY (user_id) REFERENCES users (id),
    CONSTRAINT fk_milestones_projects FOREIGN KEY (project_id) REFERENCES projects (id),
    CONSTRAINT chk_milestones_estimate_hours CHECK (estimate_hours BETWEEN 1 AND 2000),
    CONSTRAINT chk_milestones_version CHECK (version >= 0)
);
CREATE INDEX idx_milestones_user_id_project_id
    ON milestones (user_id, project_id)
    WHERE deleted_at IS NULL;

ALTER TABLE tasks
    ADD COLUMN estimate_minutes integer,
    ADD COLUMN milestone_id     uuid,
    ADD CONSTRAINT fk_tasks_milestones FOREIGN KEY (milestone_id) REFERENCES milestones (id),
    ADD CONSTRAINT chk_tasks_estimate_minutes CHECK (estimate_minutes BETWEEN 1 AND 10000);
CREATE INDEX idx_tasks_milestone_id
    ON tasks (milestone_id)
    WHERE milestone_id IS NOT NULL;
