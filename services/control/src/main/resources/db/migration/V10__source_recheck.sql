-- Preserve the exact issue and approval behind a request even while an earlier change is open.
CREATE TABLE source_recheck (
    job_id uuid PRIMARY KEY REFERENCES job,
    issue_id uuid NOT NULL REFERENCES source_issue,
    change_job_id uuid NOT NULL REFERENCES approved_change,
    source_id uuid NOT NULL,
    navigation_revision integer NOT NULL CHECK (navigation_revision > 0)
);

-- A technical error or explicit block must not offer the zero-result action in the dashboard.
UPDATE source_issue SET recheck_allowed=false
WHERE resolved_at IS NULL AND code NOT IN ('EMPTY_LIST','EMPTY_EXTRACTION') AND recheck_allowed;
