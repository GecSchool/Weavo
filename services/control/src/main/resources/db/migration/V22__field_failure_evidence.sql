-- 실패 원문은 큐 메시지에서 분리하고 출처에 귀속한다.
CREATE TABLE field_failure_evidence (
    object_key text PRIMARY KEY,
    job_id uuid NOT NULL REFERENCES job,
    project_source_id uuid NOT NULL REFERENCES project_source ON DELETE CASCADE,
    field_id uuid NOT NULL,
    expires_at timestamptz NOT NULL,
    observed_at timestamptz,
    raw_values jsonb,
    next_attempt_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    CHECK ((raw_values IS NULL) = (observed_at IS NULL))
);
CREATE INDEX field_failure_pending ON field_failure_evidence(next_attempt_at) WHERE raw_values IS NULL;
CREATE INDEX field_failure_expiry ON field_failure_evidence(expires_at);
