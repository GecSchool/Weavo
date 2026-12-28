CREATE TABLE project_deletion (
    project_id uuid PRIMARY KEY,
    job_id uuid NOT NULL UNIQUE REFERENCES job,
    finished_at timestamptz
);

CREATE TABLE account_deletion (
    owner_id uuid PRIMARY KEY,
    job_id uuid NOT NULL UNIQUE REFERENCES job,
    notify_after timestamptz,
    notified_at timestamptz
);

CREATE TABLE account_deletion_project (
    account_job_id uuid NOT NULL REFERENCES account_deletion(job_id),
    project_id uuid NOT NULL REFERENCES project_deletion(project_id),
    PRIMARY KEY (account_job_id, project_id)
);

CREATE INDEX account_deletion_project_link ON account_deletion_project(project_id);
