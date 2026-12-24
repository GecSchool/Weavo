-- A shared navigation failure can open one issue per connection for the same collection.
CREATE TABLE source_repair (
    issue_id uuid NOT NULL REFERENCES source_issue,
    collection_job_id uuid NOT NULL REFERENCES job,
    source_job_id uuid NOT NULL REFERENCES job,
    source_id uuid NOT NULL,
    project_source_id uuid,
    navigation_revision integer NOT NULL CHECK (navigation_revision > 0),
    analysis_job_id uuid UNIQUE REFERENCES job,
    status text NOT NULL,
    PRIMARY KEY (issue_id, collection_job_id),
    UNIQUE NULLS NOT DISTINCT (collection_job_id, project_source_id),
    CHECK (analysis_job_id IS NOT NULL OR status = 'NEEDS_REVIEW')
);
CREATE INDEX source_repair_pending ON source_repair(source_id, status);
