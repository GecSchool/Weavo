-- Only a confirmed END_CHANGE releases the project for another approval.
CREATE TABLE approved_change (
    change_job_id uuid PRIMARY KEY REFERENCES job,
    project_id uuid NOT NULL REFERENCES project,
    analysis_id uuid NOT NULL REFERENCES analysis,
    candidate_revision integer NOT NULL CHECK (candidate_revision > 0),
    candidate_settings jsonb NOT NULL,
    approved_samples jsonb NOT NULL,
    end_confirmed_at timestamptz,
    UNIQUE (analysis_id, candidate_revision)
);
CREATE UNIQUE INDEX approved_change_pending ON approved_change(project_id)
    WHERE end_confirmed_at IS NULL;
