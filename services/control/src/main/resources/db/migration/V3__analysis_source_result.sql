ALTER TABLE source_validation
    ADD COLUMN result_status text,
    ADD COLUMN result_error jsonb,
    ADD COLUMN intermediate_ref jsonb,
    ADD COLUMN result_job_id uuid REFERENCES job,
    ADD COLUMN result_attempt_id uuid;
