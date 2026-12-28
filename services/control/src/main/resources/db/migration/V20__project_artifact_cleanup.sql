CREATE TABLE project_artifact_cleanup (
    cleanup_job_id uuid NOT NULL REFERENCES job,
    scope_id uuid NOT NULL,
    kind text NOT NULL CHECK (kind IN ('ANALYSIS','COLLECTION')),
    removed_links jsonb NOT NULL,
    queued_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    obsolete_keys jsonb,
    completed_at timestamptz,
    PRIMARY KEY (cleanup_job_id, scope_id, kind)
);

CREATE INDEX project_artifact_cleanup_pending ON project_artifact_cleanup(queued_at)
    WHERE completed_at IS NULL;

CREATE TABLE collection_snapshot_cleanup (
    collection_job_id uuid PRIMARY KEY REFERENCES job,
    manifest_key text
);
