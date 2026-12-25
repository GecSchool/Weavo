package com.weavo.control.collection.application;

import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Service
public class ActiveConnectors {
  private final JdbcClient db;
  private final ObjectMapper json;

  ActiveConnectors(JdbcClient db, ObjectMapper json) {
    this.db = db;
    this.json = json;
  }

  public JsonNode load(UUID link, int version, int revision) {
    return db.sql(
            """
            SELECT COALESCE(jsonb_agg(jsonb_build_object(
                'field_id',field_id,'location',location,'detail_navigation',detail_navigation,'selector',selector,
                'extract',CASE WHEN extract_type IS NOT NULL THEN
                  jsonb_build_object('type',extract_type,'attribute',extract_attribute) END,
                'parser',CASE WHEN parser_code IS NOT NULL THEN jsonb_build_object('code',parser_code) END
              ) ORDER BY field_id),'[]'::jsonb)::text FROM field_connector
            WHERE project_source_id=? AND schema_version=? AND connector_revision=?
            """)
        .params(link, version, revision)
        .query((r, n) -> json.readTree(r.getString(1)))
        .single();
  }
}
