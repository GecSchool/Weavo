-- An unresolved issue owns one delivery identity, including all provider retries.
CREATE TABLE issue_notification (
    issue_id uuid PRIMARY KEY REFERENCES source_issue(issue_id) ON DELETE CASCADE,
    attempts integer NOT NULL DEFAULT 0 CHECK (attempts >= 0),
    next_attempt_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    delivered_at timestamptz
);

CREATE INDEX issue_notification_due ON issue_notification(next_attempt_at, issue_id)
    WHERE delivered_at IS NULL;
