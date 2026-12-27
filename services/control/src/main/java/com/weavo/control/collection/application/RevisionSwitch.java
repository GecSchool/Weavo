package com.weavo.control.collection.application;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** 준비 결과를 확정한 뒤 교체를 요청하고, 실제 공개가 확인되면 같은 대상의 규칙을 전환한다. */
@Service
public class RevisionSwitch {
  private final JdbcClient db;
  private final ObjectMapper json;
  private final RevisionFinish finish;

  public RevisionSwitch(JdbcClient db, ObjectMapper json, RevisionFinish finish) {
    this.db = db;
    this.json = json;
    this.finish = finish;
  }

  private record Approval(
      UUID project,
      UUID analysis,
      JsonNode candidate,
      JsonNode begin,
      JsonNode schema,
      boolean ready) {}

  private record Prepared(UUID link, UUID job, JsonNode command) {}

  private record Plan(JsonNode request, Map<UUID, JsonNode> configs) {}

  @Transactional
  public boolean dispatch(UUID change) {
    var approval = lock(change);
    if (approval == null || !approval.ready() || busy(approval.project())) return false;
    var plan = plan(change, approval);
    if (plan == null) return false;
    var job = finish.send(change, approval.project(), approval.analysis(), plan.request());
    int updated =
        db.sql(
                """
                UPDATE revision_preparation SET status='REPLACING',apply_job_id=?
                WHERE change_job_id=? AND status='READY' AND apply_job_id IS NULL AND end_job_id IS NULL
                """)
            .params(job, change)
            .update();
    if (updated != 1) throw new IllegalStateException("Revision is no longer ready");
    return true;
  }

  private Approval lock(UUID change) {
    return db.sql(
            """
            SELECT a.project_id,a.analysis_id,a.candidate_settings,o.payload->'payload',
                   prep.payload->'payload'->'schema',
                   v.status='READY' AND v.apply_job_id IS NULL AND v.end_job_id IS NULL
            FROM revision_preparation v JOIN approved_change a USING(change_job_id)
            JOIN project p ON p.project_id=a.project_id AND p.current_job_id=a.change_job_id
              AND p.current_analysis_id=a.analysis_id
            JOIN analysis x ON x.analysis_id=a.analysis_id AND x.project_id=p.project_id
            JOIN job j ON j.job_id=a.change_job_id AND j.project_id=p.project_id AND j.analysis_id=a.analysis_id
            JOIN job b ON b.parent_job_id=j.job_id AND b.job_type='DATASET_APPLY'
              AND b.project_id=p.project_id AND b.analysis_id=a.analysis_id
            JOIN outbox o ON o.job_id=b.job_id AND o.message_type='dataset.apply' AND o.worker_queue='ingestion'
            JOIN job s ON s.parent_job_id=j.job_id AND s.job_type='SCHEMA_PREPARE'
              AND s.project_id=p.project_id AND s.analysis_id=a.analysis_id
            JOIN outbox prep ON prep.job_id=s.job_id AND prep.message_type='schema.prepare' AND prep.worker_queue='ingestion'
            WHERE v.change_job_id=? AND a.end_confirmed_at IS NULL AND p.status='APPLYING'
              AND x.mode='SCHEMA_REVISION' AND x.current_revision=a.candidate_revision
              AND j.job_type='CHANGE' AND j.status='RUNNING'
              AND b.status='SUCCEEDED' AND b.accepted_event_id IS NOT NULL
              AND b.ingestion_result->>'change_state'='OPEN'
              AND b.ingestion_result->>'change_job_id'=j.job_id::text
              AND b.ingestion_result->>'project_id'=p.project_id::text
              AND o.payload->'payload'->>'operation'='BEGIN_CHANGE'
              AND o.payload->'payload'->>'change_type'='SCHEMA_REVISION'
              AND o.payload->'payload'->>'change_job_id'=j.job_id::text
              AND o.payload->'payload'->>'project_id'=p.project_id::text
              AND o.payload->'payload'->'add_project_source_ids'='[]'::jsonb
              AND o.payload->'payload'->'delete_project_source_ids'='[]'::jsonb
              AND s.status='SUCCEEDED' AND s.accepted_event_id IS NOT NULL
              AND s.ingestion_result->>'project_id'=p.project_id::text
              AND s.ingestion_result->>'change_job_id'=j.job_id::text
              AND s.ingestion_result->'schema_version'=o.payload->'payload'->'target_schema_version'
              AND prep.payload->'payload'->'schema_version'=s.ingestion_result->'schema_version'
              AND prep.payload->'payload'->>'project_id'=p.project_id::text
              AND prep.payload->'payload'->>'change_job_id'=j.job_id::text
            FOR UPDATE OF p,a,j,v
            """)
        .param(change)
        .query((r, n) ->
            new Approval(
                r.getObject(1, UUID.class),
                r.getObject(2, UUID.class),
                json.readTree(r.getString(3)),
                json.readTree(r.getString(4)),
                json.readTree(r.getString(5)),
                r.getBoolean(6)))
        .optional()
        .orElse(null);
  }

  // 정기·수동 공유 수집은 job.project_id가 없으므로 참여한 연결로 확인한다.
  private boolean busy(UUID project) {
    return db.sql(
            """
            SELECT EXISTS (
              SELECT 1 FROM job j WHERE j.status IN ('QUEUED','RUNNING')
                AND j.job_type IN ('COLLECTION','INGESTION','DATASET_APPLY')
                AND (j.project_id=? OR EXISTS (
                  SELECT 1 FROM job_project_result r JOIN project_source s USING(project_source_id)
                  WHERE r.job_id=j.job_id AND s.project_id=?)))
            """)
        .params(project, project)
        .query(Boolean.class)
        .single();
  }

  private Plan plan(UUID change, Approval approval) {
    var begin = approval.begin();
    var previous = begin.path("expected_schema_version");
    var target = begin.path("target_schema_version");
    if (!previous.isIntegralNumber()
        || !previous.canConvertToInt()
        || previous.intValue() < 1
        || !target.isIntegralNumber()
        || !target.canConvertToInt()
        || target.longValue() != previous.longValue() + 1
        || !approval.schema().equals(RevisionStart.schema(approval.candidate()))) return null;
    var configs = RevisionCollections.approved(approval.candidate(), begin, approval.schema());
    // BEGIN_CHANGE의 승인 원본은 유지한다. 동기화가 확인된 변경 전용 규칙만 덮어쓴다.
    db.sql(
            """
            SELECT project_source_id,connector_revision,field_connectors FROM pending_connector
            WHERE change_job_id=?
            """)
        .param(change)
        .query((r, n) -> {
          var link = r.getObject(1, UUID.class);
          var original = configs.get(link);
          if (original == null || r.getInt(2) <= original.path("connector_revision").asInt())
            throw new IllegalStateException("Invalid pending revision");
          var config = (tools.jackson.databind.node.ObjectNode) original.deepCopy();
          config.put("connector_revision", r.getInt(2));
          config.set("field_connectors", json.readTree(r.getString(3)));
          configs.put(link, config);
          return link;
        })
        .list();
    var active =
        new HashSet<>(
            db.sql(
                    """
                    SELECT project_source_id FROM project_source WHERE project_id=? AND status='ACTIVE'
                    ORDER BY project_source_id FOR UPDATE
                    """)
                .param(approval.project())
                .query(UUID.class)
                .list());
    if (!active.equals(configs.keySet())) return null;
    var payload =
        json.createObjectNode()
            .put("project_id", approval.project().toString())
            .put("change_job_id", change.toString())
            .put("operation", "REPLACE")
            .put("expected_schema_version", previous.intValue())
            .put("target_schema_version", target.intValue());
    payload.putArray("delete_project_source_ids");
    var sources = payload.putArray("final_project_source_ids");
    var jobs = payload.putArray("prepared_results");
    var revisions = payload.putArray("connector_revisions");
    var seen = new HashSet<UUID>();
    for (var row : prepared(change, approval)) {
      if (!active.remove(row.link()) || !seen.add(row.job())) return null;
      var config = configs.get(row.link());
      var request = row.command();
      if (!target.equals(request.get("schema_version"))
          || !approval.schema().equals(request.get("schema"))
          || !config.get("field_connectors").equals(request.get("field_connectors"))
          || !config.get("connector_revision").equals(request.get("connector_revision")))
        return null;
      var id = row.link().toString();
      sources.add(id);
      jobs.addObject().put("project_source_id", id).put("prepared_job_id", row.job().toString());
      revisions
          .addObject()
          .put("project_source_id", id)
          .set("connector_revision", config.get("connector_revision"));
    }
    return active.isEmpty() ? new Plan(payload, configs) : null;
  }

  private List<Prepared> prepared(UUID change, Approval approval) {
    return db.sql(
            """
            SELECT l.project_source_id,i.job_id,o.payload->'payload'
            FROM job_execution_link l JOIN job c ON c.job_id=l.collection_job_id AND c.parent_job_id=l.request_job_id
            JOIN project_source s ON s.project_source_id=l.project_source_id AND s.project_id=c.project_id
              AND s.source_id=c.source_id AND s.status='ACTIVE'
            JOIN shared_source sh ON sh.source_id=c.source_id AND sh.status='ACTIVE'
            JOIN job_project_result r ON r.job_id=c.job_id AND r.project_source_id=s.project_source_id
            JOIN job i ON i.job_id=r.ingestion_job_id AND i.parent_job_id=c.job_id
              AND i.project_id=c.project_id AND i.source_id=c.source_id
            JOIN job_project_result w ON w.job_id=i.job_id AND w.project_source_id=s.project_source_id
            JOIN outbox o ON o.job_id=i.job_id AND o.message_type='ingestion.execute' AND o.worker_queue='ingestion'
            WHERE l.request_job_id=? AND c.project_id=? AND c.analysis_id=? AND l.status='SUCCEEDED'
              AND c.job_type='COLLECTION' AND c.status='SUCCEEDED' AND c.accepted_event_id IS NOT NULL
              AND r.status='SUCCEEDED' AND r.can_ingest AND r.error IS NULL
              AND i.job_type='INGESTION' AND i.status='SUCCEEDED' AND i.accepted_event_id IS NOT NULL
              AND w.status='SUCCEEDED' AND w.error IS NULL AND w.normal_extracted_record_count>0
              AND o.payload->>'job_id'=i.job_id::text AND o.payload->>'parent_job_id'=c.job_id::text
              AND o.payload->'payload'->>'mode'='PREPARE'
              AND o.payload->'payload'->>'project_id'=c.project_id::text
              AND o.payload->'payload'->>'project_source_id'=s.project_source_id::text
              AND o.payload->'payload'->>'source_id'=s.source_id::text
              AND o.payload->'payload'->>'change_job_id'=l.request_job_id::text
              AND i.ingestion_result @> jsonb_build_object(
                'project_id',c.project_id,'project_source_id',s.project_source_id,'source_id',s.source_id,
                'change_job_id',l.request_job_id,'mode','PREPARE','status','SUCCEEDED','error',NULL,
                'dataset_revision',NULL,'normal_extracted_record_count',w.normal_extracted_record_count,
                'schema_version',o.payload->'payload'->'schema_version',
                'connector_revision',o.payload->'payload'->'connector_revision')
            ORDER BY l.project_source_id
            """)
        .params(change, approval.project(), approval.analysis())
        .query((r, n) ->
            new Prepared(
                r.getObject(1, UUID.class),
                r.getObject(2, UUID.class),
                json.readTree(r.getString(3))))
        .list();
  }

  @Transactional(propagation = Propagation.MANDATORY)
  void activate(UUID change, UUID project, JsonNode request) {
    var approval = lock(change);
    if (approval == null || !project.equals(approval.project()))
      throw new IllegalStateException("Missing current revision approval");
    var plan = plan(change, approval);
    if (plan == null || !plan.request().equals(request))
      throw new IllegalStateException("Applied revision differs from prepared results");
    int version = request.get("target_schema_version").intValue();
    for (var entry : plan.configs().entrySet()) {
      var link = entry.getKey();
      var revision = entry.getValue().get("connector_revision").intValue();
      var connectors = entry.getValue().get("field_connectors");
      int inserted =
          db.sql(
                  """
                  INSERT INTO field_connector(project_source_id,schema_version,field_id,connector_revision,
                    location,detail_navigation,selector,extract_type,extract_attribute,parser_code)
                  SELECT ?,?,(f->>'field_id')::uuid,?,f->>'location',nullif(f->'detail_navigation','null'::jsonb),
                    f->>'selector',f->'extract'->>'type',f->'extract'->>'attribute',f->'parser'->>'code'
                  FROM jsonb_array_elements(CAST(? AS jsonb)) AS f
                  """)
              .params(link, version, revision, connectors.toString())
              .update();
      if (inserted != connectors.size()) throw new IllegalStateException("Incomplete revision");
      int updated =
          db.sql(
                  """
                  UPDATE project_source SET connector_revision=?,last_success_at=clock_timestamp()
                  WHERE project_source_id=? AND project_id=? AND status='ACTIVE'
                  """)
              .params(revision, link, project)
              .update();
      if (updated != 1) throw new IllegalStateException("Revision target changed");
    }
    db.sql(
            """
            UPDATE shared_source sh SET navigation_revision=pc.navigation_revision,list_navigation_rules=pc.navigation_rules
            FROM pending_connector pc JOIN project_source s USING(project_source_id)
            WHERE pc.change_job_id=? AND s.source_id=sh.source_id AND pc.navigation_revision>sh.navigation_revision
              AND NOT EXISTS (SELECT 1 FROM project_source other WHERE other.source_id=s.source_id
                              AND other.project_source_id<>s.project_source_id)
            """)
        .param(change)
        .update();
    db.sql(
            "UPDATE project SET source_mapping_revision=source_mapping_revision+1 WHERE project_id=?")
        .param(project)
        .update();
  }
}
