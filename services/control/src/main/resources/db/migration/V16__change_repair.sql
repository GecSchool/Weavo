-- 승인된 정의와 공개 규칙은 유지하고 OPEN 변경의 동기화가 확인된 규칙만 기록한다.
ALTER TABLE source_repair ADD COLUMN change_job_id uuid REFERENCES approved_change(change_job_id);
CREATE INDEX source_repair_change ON source_repair(change_job_id, collection_job_id)
    WHERE change_job_id IS NOT NULL;

CREATE TABLE pending_connector (
    change_job_id uuid NOT NULL REFERENCES approved_change(change_job_id),
    project_source_id uuid NOT NULL REFERENCES project_source(project_source_id),
    connector_revision integer NOT NULL CHECK (connector_revision > 0),
    field_connectors jsonb NOT NULL,
    navigation_revision integer NOT NULL CHECK (navigation_revision > 0),
    navigation_rules jsonb NOT NULL,
    PRIMARY KEY (change_job_id, project_source_id)
);
