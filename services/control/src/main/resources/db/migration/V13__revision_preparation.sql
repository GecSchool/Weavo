-- 기존 공개 규칙은 전환이 확인될 때까지 변경하지 않는다.
CREATE TABLE revision_preparation (
    change_job_id uuid PRIMARY KEY REFERENCES approved_change,
    status text NOT NULL,
    apply_job_id uuid UNIQUE REFERENCES job,
    end_job_id uuid UNIQUE REFERENCES job
);
