ALTER TABLE project_artifact_cleanup
    ADD COLUMN next_attempt_at timestamptz NOT NULL DEFAULT clock_timestamp();

ALTER TABLE project_artifact_cleanup DROP CONSTRAINT project_artifact_cleanup_kind_check;
ALTER TABLE project_artifact_cleanup ADD CONSTRAINT project_artifact_cleanup_kind_check
    CHECK (kind IN ('ANALYSIS','COLLECTION','RETIRE'));
