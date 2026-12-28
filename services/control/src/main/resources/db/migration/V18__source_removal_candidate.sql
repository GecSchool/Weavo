CREATE TABLE source_removal_candidate (
    analysis_id uuid NOT NULL REFERENCES analysis,
    project_source_id uuid NOT NULL REFERENCES project_source,
    PRIMARY KEY (analysis_id, project_source_id)
);
