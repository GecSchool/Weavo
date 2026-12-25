CREATE TABLE project_schema_review_candidate (
    project_id uuid NOT NULL REFERENCES project,
    review_job_id uuid NOT NULL REFERENCES job,
    analysis_id uuid NOT NULL UNIQUE REFERENCES analysis,
    PRIMARY KEY (project_id, review_job_id)
);
