CREATE TABLE revision_candidate_baseline (
    analysis_id uuid PRIMARY KEY REFERENCES analysis,
    previous_analysis_id uuid REFERENCES analysis,
    start_job_id uuid NOT NULL REFERENCES job,
    published_version integer NOT NULL CHECK (published_version > 0),
    published_schema jsonb NOT NULL,
    active_sources jsonb NOT NULL
);
