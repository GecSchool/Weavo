-- Keep deletion work until the remote schedule is gone, even if the local source has been deleted.
CREATE TABLE collection_schedule (
    source_id uuid PRIMARY KEY,
    start_at timestamptz NOT NULL,
    schedule_arn text,
    next_check_at timestamptz NOT NULL DEFAULT now(),
    lease_id uuid,
    lease_until timestamptz,
    failures integer NOT NULL DEFAULT 0 CHECK (failures >= 0),
    CHECK ((lease_id IS NULL) = (lease_until IS NULL))
);

CREATE INDEX collection_schedule_due ON collection_schedule(next_check_at,source_id);
