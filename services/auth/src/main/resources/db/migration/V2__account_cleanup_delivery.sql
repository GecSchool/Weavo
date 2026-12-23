-- Keep only a structured failure code when Control cannot finish cleanup.
ALTER TABLE account_cleanup
    ADD COLUMN failure_code text,
    ADD COLUMN attempts integer NOT NULL DEFAULT 0;

CREATE UNIQUE INDEX account_cleanup_job ON account_cleanup (cleanup_job_id)
    WHERE cleanup_job_id IS NOT NULL;
CREATE INDEX account_cleanup_pending ON account_cleanup (updated_at)
    WHERE status = 'PENDING';
