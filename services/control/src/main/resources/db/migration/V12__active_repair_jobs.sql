-- 동기화 전후의 수집·적재 작업은 승인 변경의 자식과 구분한다.
ALTER TABLE source_repair
    ADD COLUMN sync_job_id uuid UNIQUE REFERENCES job,
    ADD COLUMN recovery_job_id uuid UNIQUE REFERENCES job;
