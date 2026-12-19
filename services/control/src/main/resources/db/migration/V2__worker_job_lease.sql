ALTER TABLE job
    ADD COLUMN start_deadline timestamptz,
    ADD COLUMN run_seconds integer CHECK (run_seconds > 0),
    ADD COLUMN run_deadline timestamptz;
ALTER TABLE outbox ADD COLUMN worker_queue text;
CREATE UNIQUE INDEX worker_command_per_job ON outbox(job_id) WHERE worker_queue IS NOT NULL;
CREATE INDEX worker_dispatch_due ON outbox(next_attempt_at) WHERE worker_queue IS NOT NULL;
CREATE TABLE worker_attempt (
    job_id uuid NOT NULL REFERENCES job,
    attempt_id uuid NOT NULL,
    PRIMARY KEY(job_id, attempt_id)
);
