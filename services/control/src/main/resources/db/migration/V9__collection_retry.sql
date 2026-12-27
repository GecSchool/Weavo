-- A fresh capture after an explicit, final collection failure is distinct from SQS redelivery.
CREATE TABLE collection_retry (
    original_job_id uuid PRIMARY KEY REFERENCES job(job_id),
    retry_job_id uuid NOT NULL UNIQUE REFERENCES job(job_id),
    CHECK (original_job_id <> retry_job_id)
);
