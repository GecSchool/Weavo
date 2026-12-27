package com.weavo.control.analysis.application;

import com.weavo.control.collection.infrastructure.CollectionInputs;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

@Service
public class SourceRemovalPreview {
  private final JdbcClient db;
  private final CollectionInputs inputs;
  private final ObjectMapper json;

  public SourceRemovalPreview(JdbcClient db, CollectionInputs inputs, ObjectMapper json) {
    this.db = db;
    this.inputs = inputs;
    this.json = json;
  }

  List<UUID> targets(UUID analysis) {
    return db.sql(
            "SELECT project_source_id FROM source_removal_candidate WHERE analysis_id=? ORDER BY project_source_id")
        .param(analysis)
        .query(UUID.class)
        .list();
  }

  boolean available(UUID project, List<UUID> links) {
    return links.stream().allMatch(link -> count(project, link) != null);
  }

  ObjectNode view(UUID project, UUID analysis, int revision, boolean only) {
    var links = targets(analysis);
    if (links.isEmpty()) return null;
    var preview = json.createObjectNode().put("revision", revision).put("removal_only", only);
    var sources = preview.putArray("sources");
    for (var link : links) {
      Long count = count(project, link);
      sources
          .addObject()
          .put("project_source_id", link.toString())
          .put("status", count == null ? "UNAVAILABLE" : "READY")
          .put("record_count", count);
    }
    return preview;
  }

  private Long count(UUID project, UUID link) {
    try {
      return inputs.deletionCount(project, link);
    } catch (IllegalStateException | IllegalArgumentException unavailable) {
      return null;
    }
  }
}
