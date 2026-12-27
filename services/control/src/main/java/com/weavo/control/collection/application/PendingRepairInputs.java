package com.weavo.control.collection.application;

import com.weavo.control.collection.application.RepairRequests.Connection;
import com.weavo.control.collection.application.RepairRequests.Failure;
import com.weavo.control.collection.infrastructure.CollectionInputs.Input;
import com.weavo.worker.infrastructure.messaging.ContractViolationException;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** OPEN 변경의 현재 자식 수집에 사용한 규칙과 승인 당시의 샘플을 함께 확인한다. */
@Service
final class PendingRepairInputs {
  private static final int MAX_ATTEMPTS = 3;
  private final JdbcClient db;
  private final ObjectMapper json;
  private final String bucket;

  PendingRepairInputs(
      JdbcClient db,
      ObjectMapper json,
      @Value("${weavo.aws.bucket:${WEAVO_S3_BUCKET:weavo-local-artifacts}}") String bucket) {
    this.db = db;
    this.json = json;
    this.bucket = bucket;
  }

  record Plan(UUID change, Failure failure, Connection connection, Input input) {
    Map<UUID, Input> data() {
      return Map.of(failure.link(), input);
    }
  }

  // S3 검증 중 변경이 종료되거나 연결·이동 규칙·근거가 바뀐 경우 이전 결과를 채택하지 않는다.
  boolean current(UUID source, UUID change, UUID job, JsonNode request) {
    var plan = find(source, job);
    if (plan == null || !change.equals(plan.change())) return false;
    try {
      var expected =
          RepairCommand.build(
              json,
              UUID.fromString(request.get("analysis_id").stringValue()),
              plan.failure(),
              List.of(plan.connection()),
              plan.data());
      return request.equals(expected);
    } catch (ContractViolationException invalid) {
      return false;
    }
  }

  // shared_source 잠금 안에서 신규 요청과 결과 채택에 같은 조건을 적용한다.
  Plan find(UUID source, UUID job) {
    var query =
        db.sql(
                """
                SELECT a.change_job_id,i.issue_id,c.job_id,i.project_id,i.project_source_id,i.code,i.evidence,
                       sh.navigation_revision,coalesce(pc.navigation_rules,sh.list_navigation_rules) AS navigation,
                       target AS requested_target,
                       (SELECT sample->'sample_ref' FROM jsonb_array_elements(a.approved_samples) sample
                        WHERE sample->>'project_source_id'=s.project_source_id::text
                          AND sample->'sample_revision' BETWEEN '1'::jsonb AND to_jsonb(a.candidate_revision)
                          AND sample->'sample_ref'->>'bucket'=:bucket
                          AND sample->'sample_ref'->>'key'='analysis/'||a.analysis_id::text||'/revisions/'||
                            (sample->>'sample_revision')||'/'||s.project_source_id::text||'/'||
                            (sample->>'job_id')||'/'||(sample->>'attempt_id')||'/sample.json') AS sample_ref,
                       NOT EXISTS (SELECT 1 FROM project_source other WHERE other.source_id=sh.source_id
                         AND other.project_source_id<>s.project_source_id) AS single_link,
                       (SELECT count(*) FROM source_repair d JOIN source_issue previous USING(issue_id)
                        WHERE d.change_job_id=a.change_job_id AND d.analysis_job_id IS NOT NULL
                          AND previous.project_source_id=s.project_source_id) AS attempts
                FROM shared_source sh JOIN project_source s USING(source_id)
                JOIN project p USING(project_id)
                JOIN approved_change a ON a.project_id=p.project_id AND a.change_job_id=p.current_job_id
                  AND a.analysis_id=p.current_analysis_id AND a.end_confirmed_at IS NULL
                JOIN job parent ON parent.job_id=a.change_job_id AND parent.status='RUNNING' AND parent.job_type='CHANGE'
                JOIN job b ON b.parent_job_id=a.change_job_id AND b.job_type='DATASET_APPLY'
                  AND b.project_id=a.project_id AND b.status='SUCCEEDED' AND b.accepted_event_id IS NOT NULL
                  AND b.ingestion_result->>'operation'='BEGIN_CHANGE' AND b.ingestion_result->>'change_state'='OPEN'
                  AND b.ingestion_result->>'change_job_id'=a.change_job_id::text
                JOIN outbox bo ON bo.job_id=b.job_id AND bo.message_type='dataset.apply'
                  AND bo.payload->'payload'->>'operation'='BEGIN_CHANGE'
                JOIN LATERAL jsonb_array_elements(bo.payload->'payload'->'target_connector_revisions') guard
                  ON guard->>'project_source_id'=s.project_source_id::text
                JOIN LATERAL jsonb_array_elements(a.candidate_settings->'source_configs') cfg
                  ON cfg->>'project_source_id'=s.project_source_id::text
                    AND cfg->'connector_revision'=guard->'connector_revision'
                LEFT JOIN pending_connector pc ON pc.change_job_id=a.change_job_id
                  AND pc.project_source_id=s.project_source_id
                JOIN job_execution_link l ON l.request_job_id=a.change_job_id AND l.project_source_id=s.project_source_id
                  AND l.status='NEEDS_REVIEW'
                JOIN job c ON c.job_id=l.collection_job_id AND c.parent_job_id=a.change_job_id
                  AND c.project_id=a.project_id AND c.analysis_id=a.analysis_id AND c.source_id=sh.source_id
                JOIN job_project_result r ON r.job_id=c.job_id AND r.project_source_id=s.project_source_id
                JOIN source_issue i ON i.project_id=s.project_id AND i.project_source_id=s.project_source_id
                  AND i.evidence->>'collection_job_id'=c.job_id::text AND i.resolved_at IS NULL
                JOIN outbox o ON o.job_id=c.job_id AND o.message_type='collection.execute' AND o.worker_queue='priority'
                JOIN LATERAL jsonb_array_elements(o.payload->'payload'->'projects') target
                  ON target->>'project_source_id'=s.project_source_id::text AND target->>'project_id'=s.project_id::text
                WHERE sh.source_id=:source AND sh.status='ACTIVE' AND p.status='APPLYING'
                  AND c.job_type='COLLECTION' AND c.status IN ('SUCCEEDED','PARTIAL','FAILED')
                  AND c.accepted_event_id IS NOT NULL AND c.collection_stop_reason NOT IN
                    ('ACCESS_BLOCKED','CANCELLED','TECHNICAL_FAILURE','EMPTY_LIST')
                  AND i.evidence->>'source_job_id' IN (c.job_id::text,r.ingestion_job_id::text)
                  AND i.evidence->>'scope' IN ('SOURCE','PROJECT_SOURCE')
                  AND (i.code='NAVIGATION_FAILED' OR (i.evidence->>'scope'='PROJECT_SOURCE'
                    AND i.code IN ('FIELD_EXTRACTION_FAILED','TYPE_CONVERSION_FAILED','PARSER_FAILED')))
                  AND ((o.payload->'payload'->>'execution_reason'='INITIAL' AND s.status='APPLYING'
                    AND bo.payload->'payload'->>'change_type' IN ('INITIAL','SOURCE_CHANGE'))
                    OR (o.payload->'payload'->>'execution_reason'='REVISION' AND s.status='ACTIVE'
                    AND bo.payload->'payload'->>'change_type'='SCHEMA_REVISION'))
                  AND o.payload->'payload'->>'navigation_revision'=coalesce(pc.navigation_revision,sh.navigation_revision)::text
                  AND o.payload->'payload'->'navigation'=coalesce(pc.navigation_rules,sh.list_navigation_rules)
                  AND target->>'collection_mode'='FULL' AND target->'latest_records'='[]'::jsonb
                  AND target->'schema_version'=guard->'schema_version'
                  AND target->'connector_revision'=coalesce(to_jsonb(pc.connector_revision),guard->'connector_revision')
                  AND target->'field_connectors'=coalesce(pc.field_connectors,cfg->'field_connectors')
                  AND NOT EXISTS (SELECT 1 FROM job j JOIN outbox e USING(job_id)
                    WHERE j.parent_job_id=a.change_job_id AND e.payload->'payload'->>'operation'='END_CHANGE')
                  AND NOT EXISTS (SELECT 1 FROM revision_preparation v WHERE v.change_job_id=a.change_job_id)
                """
                    + (job == null ? AVAILABLE : RUNNING)
                    + """
                    ORDER BY (i.evidence->>'scope'='SOURCE') DESC,i.occurred_at,i.issue_id
                    LIMIT 1 FOR UPDATE OF a,i,l,p,s,parent
                    """)
            .param("source", source)
            .param("bucket", bucket);
    if (job != null) query.param("job", job);
    return query
        .query((r, n) -> {
          var failure =
              new Failure(
                  r.getObject("issue_id", UUID.class),
                  r.getObject("job_id", UUID.class),
                  source,
                  r.getObject("project_id", UUID.class),
                  r.getObject("project_source_id", UUID.class),
                  r.getString("code"),
                  json.readTree(r.getString("evidence")),
                  r.getInt("navigation_revision"),
                  json.readTree(r.getString("navigation")));
          var target = json.readTree(r.getString("requested_target"));
          int version = target.get("schema_version").intValue();
          var input = new Input(version, target.get("schema"), json.createArrayNode());
          // 공유 이동 규칙은 다른 연결의 기준까지 확인하지 못하면 자동 교체하지 않는다.
          String ref = r.getString("sample_ref");
          int attempt = r.getInt("attempts") + (job == null ? 1 : 0);
          boolean allowed =
              attempt <= MAX_ATTEMPTS && (!failure.shared() || r.getBoolean("single_link"));
          var connection =
              new Connection(
                  failure.project(),
                  failure.link(),
                  version,
                  target.get("connector_revision").intValue(),
                  target.get("field_connectors"),
                  allowed && ref != null ? json.readTree(ref) : null);
          return new Plan(r.getObject("change_job_id", UUID.class), failure, connection, input);
        })
        .optional()
        .orElse(null);
  }

  private static final String AVAILABLE =
      """
        AND NOT EXISTS (SELECT 1 FROM source_repair d WHERE d.source_id=sh.source_id
          AND (d.status IN ('ANALYZING','VERIFIED','SYNCING','SYNCED','COLLECTING')
            OR (d.collection_job_id=c.job_id AND (d.project_source_id IS NULL OR d.project_source_id=s.project_source_id))))
      """;

  private static final String RUNNING =
      """
        AND EXISTS (SELECT 1 FROM source_repair d WHERE d.analysis_job_id=:job AND d.issue_id=i.issue_id
          AND d.change_job_id=a.change_job_id AND d.collection_job_id=c.job_id
          AND d.source_job_id::text=i.evidence->>'source_job_id' AND d.navigation_revision=sh.navigation_revision
          AND d.status='ANALYZING' AND (d.project_source_id=s.project_source_id OR d.project_source_id IS NULL))
      """;
}
