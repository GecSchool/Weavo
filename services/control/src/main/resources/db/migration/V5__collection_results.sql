-- Worker result references address immutable S3 objects. Ingestion replies arrive inline.
ALTER TABLE job
    ADD COLUMN ingestion_result jsonb,
    ADD COLUMN collection_stop_reason text;

UPDATE job SET ingestion_result=accepted_result_ref, accepted_result_ref=NULL
WHERE job_type IN ('DATASET_APPLY', 'SCHEMA_PREPARE')
  AND accepted_result_ref IS NOT NULL
  AND accepted_result_ref ? 'change_job_id';

ALTER TABLE job_project_result
    ADD COLUMN null_skipped_record_count bigint CHECK (null_skipped_record_count >= 0),
    ADD COLUMN can_ingest boolean,
    ADD COLUMN ingestion_job_id uuid UNIQUE REFERENCES job(job_id);
