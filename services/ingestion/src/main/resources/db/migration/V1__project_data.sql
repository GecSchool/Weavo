CREATE TABLE project_data_state (
    project_id uuid PRIMARY KEY,
    active_schema_version integer,
    schema_metadata_revision bigint,
    dataset_revision bigint NOT NULL DEFAULT 0,
    write_state text NOT NULL,
    open_change_job_id uuid,
    CHECK ((active_schema_version IS NULL) = (schema_metadata_revision IS NULL))
);

CREATE TABLE project_schema (
    project_id uuid NOT NULL REFERENCES project_data_state,
    schema_version integer NOT NULL CHECK (schema_version > 0),
    status text NOT NULL,
    change_job_id uuid,
    PRIMARY KEY (project_id, schema_version)
);

CREATE TABLE schema_field (
    project_id uuid NOT NULL,
    schema_version integer NOT NULL,
    field_id uuid NOT NULL,
    api_name text NOT NULL,
    display_name text NOT NULL,
    description text,
    display_order integer NOT NULL CHECK (display_order >= 0),
    field_type text NOT NULL,
    nullable boolean NOT NULL,
    PRIMARY KEY (project_id, schema_version, field_id),
    FOREIGN KEY (project_id, schema_version) REFERENCES project_schema,
    UNIQUE (project_id, schema_version, api_name),
    UNIQUE (project_id, schema_version, display_order) DEFERRABLE INITIALLY DEFERRED
);

CREATE TABLE record (
    project_id uuid NOT NULL,
    record_id bigint GENERATED ALWAYS AS IDENTITY,
    project_source_id uuid NOT NULL,
    schema_version integer NOT NULL,
    prepare_job_id uuid,
    field_values jsonb NOT NULL CHECK (jsonb_typeof(field_values) = 'object'),
    source_url text,
    collected_at timestamptz NOT NULL,
    PRIMARY KEY (project_id, record_id),
    FOREIGN KEY (project_id, schema_version) REFERENCES project_schema
);
CREATE INDEX record_latest ON record (project_id, schema_version, project_source_id, record_id DESC)
    WHERE prepare_job_id IS NULL;
CREATE INDEX record_pending ON record (prepare_job_id) WHERE prepare_job_id IS NOT NULL;

CREATE TABLE change_guard (
    project_id uuid NOT NULL REFERENCES project_data_state,
    change_job_id uuid NOT NULL,
    change_type text NOT NULL,
    status text NOT NULL,
    disposition text,
    expected_schema_version integer,
    target_schema_version integer NOT NULL,
    target_project_source_ids jsonb NOT NULL,
    add_project_source_ids jsonb NOT NULL,
    delete_project_source_ids jsonb NOT NULL,
    pending_connector_revisions jsonb NOT NULL,
    PRIMARY KEY (project_id, change_job_id)
);
CREATE UNIQUE INDEX change_guard_open ON change_guard (project_id) WHERE status = 'OPEN';

CREATE TABLE source_write_guard (
    project_id uuid NOT NULL REFERENCES project_data_state,
    project_source_id uuid NOT NULL,
    active_schema_version integer,
    active_connector_revision integer,
    deleted_at timestamptz,
    PRIMARY KEY (project_id, project_source_id)
);

CREATE TABLE api_key (
    key_id uuid PRIMARY KEY,
    project_id uuid NOT NULL REFERENCES project_data_state,
    name text NOT NULL,
    secret_hash text NOT NULL UNIQUE,
    revoked_at timestamptz
);

-- Retried jobs must remain identifiable even after user data has been removed.
CREATE TABLE ingestion_receipt (
    job_id uuid PRIMARY KEY,
    project_id uuid NOT NULL,
    project_source_id uuid,
    change_job_id uuid,
    schema_version integer,
    status text NOT NULL,
    operation_or_mode text NOT NULL,
    request_hash text NOT NULL,
    connector_revision integer,
    normal_extracted_record_count integer CHECK (normal_extracted_record_count >= 0)
);

CREATE TABLE result_outbox (
    event_id uuid PRIMARY KEY,
    job_id uuid NOT NULL REFERENCES ingestion_receipt,
    message_type text NOT NULL,
    payload jsonb NOT NULL,
    published_at timestamptz
);
CREATE INDEX result_outbox_pending ON result_outbox (job_id) WHERE published_at IS NULL;
