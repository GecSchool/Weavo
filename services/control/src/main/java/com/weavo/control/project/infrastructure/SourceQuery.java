package com.weavo.control.project.infrastructure;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class SourceQuery {
  public record Mapping(UUID projectSourceId, UUID sourceId) {}

  public record ProjectMappings(UUID projectId, long mappingRevision, List<Mapping> sources) {}

  public static final class Unavailable extends RuntimeException {}

  private final JdbcClient db;

  public SourceQuery(JdbcClient db) {
    this.db = db;
  }

  public List<Mapping> resolve(List<UUID> ids) {
    if (ids.isEmpty()) return List.of();
    var rows =
        db.sql(
                """
                SELECT project_source_id,source_id FROM readable_source_mapping
                WHERE project_source_id IN (:ids) ORDER BY project_source_id
                """)
            .param("ids", ids)
            .query((rs, n) -> new Mapping(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class)))
            .list();
    if (rows.size() != ids.size()) throw new Unavailable();
    return rows;
  }

  public ProjectMappings mappings(UUID project) {
    return db.sql(
            """
            SELECT p.source_mapping_revision,s.project_source_id,s.source_id FROM project p
            LEFT JOIN readable_source_mapping s USING(project_id)
            WHERE p.project_id=? ORDER BY s.project_source_id
            """)
        .param(project)
        .query(rs -> {
          if (!rs.next()) throw new Unavailable();
          long revision = rs.getLong(1);
          var rows = new ArrayList<Mapping>();
          do {
            var id = rs.getObject(2, UUID.class);
            if (id != null) rows.add(new Mapping(id, rs.getObject(3, UUID.class)));
          } while (rs.next());
          return new ProjectMappings(project, revision, rows);
        });
  }
}
