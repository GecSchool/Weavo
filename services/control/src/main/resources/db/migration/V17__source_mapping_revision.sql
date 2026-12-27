CREATE VIEW readable_source_mapping AS
SELECT project_id, project_source_id, source_id
FROM project_source
WHERE status IN ('APPLYING', 'ACTIVE') AND source_id IS NOT NULL;

-- Keep the cursor revision in the same transaction as the visible mapping.
CREATE FUNCTION bump_source_mapping_revision() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE
    before_id uuid;
    after_id uuid;
BEGIN
    IF TG_OP <> 'INSERT' AND OLD.status IN ('APPLYING', 'ACTIVE') THEN
        before_id := OLD.source_id;
    END IF;
    IF TG_OP <> 'DELETE' AND NEW.status IN ('APPLYING', 'ACTIVE') THEN
        after_id := NEW.source_id;
    END IF;
    IF before_id IS DISTINCT FROM after_id THEN
        UPDATE project SET source_mapping_revision = source_mapping_revision + 1
        WHERE project_id = COALESCE(NEW.project_id, OLD.project_id);
    END IF;
    RETURN NULL;
END;
$$;

CREATE TRIGGER source_mapping_revision
AFTER INSERT OR UPDATE OF source_id, status OR DELETE ON project_source
FOR EACH ROW EXECUTE FUNCTION bump_source_mapping_revision();
