-- Scheduler retries the same source and scheduled instant with a different delivery ID.
-- Keep ignored slots even after the source has gone away.
CREATE TABLE collection_schedule_slot (
    source_id uuid NOT NULL,
    scheduled_at timestamptz NOT NULL,
    received_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    collection_job_id uuid REFERENCES job,
    ignored boolean NOT NULL DEFAULT false,
    PRIMARY KEY (source_id, scheduled_at),
    CHECK (NOT ignored OR collection_job_id IS NULL)
);

CREATE INDEX collection_schedule_pending ON collection_schedule_slot(source_id)
    WHERE collection_job_id IS NULL AND NOT ignored;
