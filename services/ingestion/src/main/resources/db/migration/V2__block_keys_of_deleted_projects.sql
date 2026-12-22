-- A key request that waited for the project deletion must not recreate a key afterwards.
CREATE FUNCTION require_active_project() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    PERFORM 1 FROM project_data_state WHERE project_id = NEW.project_id AND write_state = 'ACTIVE' FOR SHARE;
    IF NOT FOUND THEN
        RAISE EXCEPTION 'Project is not active' USING ERRCODE = 'foreign_key_violation';
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER api_key_active_project BEFORE INSERT ON api_key
    FOR EACH ROW EXECUTE FUNCTION require_active_project();
