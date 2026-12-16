CREATE TABLE project (
    project_id uuid PRIMARY KEY,
    owner_id uuid NOT NULL,
    name text NOT NULL,
    collection_purpose text NOT NULL,
    email_enabled boolean NOT NULL,
    source_mapping_revision bigint NOT NULL DEFAULT 0,
    status text NOT NULL,
    current_analysis_id uuid,
    current_job_id uuid
);
CREATE INDEX project_owner ON project (owner_id, project_id);

CREATE TABLE project_creation (
    owner_id uuid NOT NULL,
    idempotency_key text NOT NULL,
    request_hash text NOT NULL,
    project_id uuid NOT NULL,
    expires_at timestamptz NOT NULL,
    PRIMARY KEY (owner_id, idempotency_key)
);

CREATE TABLE shared_source (
    source_id uuid PRIMARY KEY,
    list_url text NOT NULL,
    navigation_revision integer NOT NULL,
    list_navigation_rules jsonb NOT NULL,
    latest_snapshot_ref jsonb,
    status text NOT NULL
);
CREATE INDEX shared_source_url ON shared_source (list_url);

CREATE TABLE project_source (
    project_source_id uuid PRIMARY KEY,
    project_id uuid NOT NULL REFERENCES project,
    source_id uuid REFERENCES shared_source,
    submitted_list_url text NOT NULL,
    status text NOT NULL,
    connector_revision integer,
    last_success_at timestamptz,
    next_scheduled_at timestamptz
);
CREATE INDEX project_source_project ON project_source (project_id);
CREATE INDEX project_source_shared ON project_source (source_id);

CREATE TABLE field_connector (
    project_source_id uuid NOT NULL REFERENCES project_source,
    schema_version integer NOT NULL,
    field_id uuid NOT NULL,
    connector_revision integer NOT NULL,
    location text NOT NULL,
    detail_navigation jsonb,
    selector text,
    extract_type text,
    extract_attribute text,
    parser_code text,
    PRIMARY KEY (project_source_id, schema_version, connector_revision, field_id)
);

CREATE TABLE analysis (
    analysis_id uuid PRIMARY KEY,
    project_id uuid REFERENCES project,
    source_id uuid REFERENCES shared_source,
    mode text NOT NULL,
    current_revision integer NOT NULL,
    candidate_settings jsonb,
    recommendation_sample_count integer,
    status text NOT NULL,
    CHECK (project_id IS NOT NULL OR source_id IS NOT NULL)
);
CREATE INDEX analysis_project ON analysis (project_id);

CREATE TABLE source_validation (
    analysis_id uuid NOT NULL REFERENCES analysis,
    candidate_revision integer NOT NULL,
    project_source_id uuid NOT NULL REFERENCES project_source,
    validation_status text NOT NULL,
    sample_ref jsonb,
    sample_revision integer,
    inheritance_reason text,
    PRIMARY KEY (analysis_id, candidate_revision, project_source_id),
    CHECK ((sample_ref IS NULL) = (sample_revision IS NULL))
);

-- Retain job identifiers independently of deleted project and source rows.
CREATE TABLE job (
    job_id uuid PRIMARY KEY,
    parent_job_id uuid REFERENCES job,
    project_id uuid,
    source_id uuid,
    analysis_id uuid,
    job_type text NOT NULL,
    status text NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    started_at timestamptz,
    completed_at timestamptz,
    active_attempt_id uuid,
    lease_expires_at timestamptz,
    accepted_event_id uuid UNIQUE,
    accepted_result_ref jsonb
);
CREATE INDEX job_recent ON job (project_id, created_at DESC, job_id DESC);
CREATE INDEX job_parent ON job (parent_job_id);

CREATE TABLE job_project_result (
    job_id uuid NOT NULL REFERENCES job,
    project_source_id uuid NOT NULL,
    status text NOT NULL,
    started_at timestamptz,
    completed_at timestamptz,
    duration_ms bigint,
    list_item_count integer,
    normal_extracted_record_count integer,
    error jsonb,
    PRIMARY KEY (job_id, project_source_id)
);
CREATE INDEX job_result_source ON job_project_result (project_source_id, job_id);

CREATE TABLE job_execution_link (
    request_job_id uuid NOT NULL REFERENCES job,
    collection_job_id uuid NOT NULL,
    project_source_id uuid NOT NULL,
    status text NOT NULL,
    PRIMARY KEY (request_job_id, collection_job_id, project_source_id),
    FOREIGN KEY (collection_job_id, project_source_id)
        REFERENCES job_project_result (job_id, project_source_id)
);

CREATE TABLE source_issue (
    issue_id uuid PRIMARY KEY,
    project_id uuid NOT NULL,
    project_source_id uuid NOT NULL,
    code text NOT NULL,
    recheck_allowed boolean NOT NULL,
    evidence jsonb,
    occurred_at timestamptz NOT NULL,
    resolved_at timestamptz
);
CREATE UNIQUE INDEX source_issue_open ON source_issue (project_source_id, code)
    WHERE resolved_at IS NULL;

CREATE TABLE received_event (
    event_id uuid PRIMARY KEY,
    job_id uuid NOT NULL REFERENCES job,
    attempt_id uuid,
    received_at timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE outbox (
    event_id uuid PRIMARY KEY,
    job_id uuid NOT NULL REFERENCES job,
    message_type text NOT NULL,
    payload jsonb NOT NULL,
    published_at timestamptz,
    attempts integer NOT NULL DEFAULT 0,
    next_attempt_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX outbox_pending ON outbox (next_attempt_at) WHERE published_at IS NULL;
