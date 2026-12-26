package com.weavo.control.collection.application;

import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** 중간 관찰과 최종 결과에서 같은 연결의 열린 문제를 공유한다. */
@Service
@Transactional(propagation = Propagation.MANDATORY)
public class SourceIssues {
  private static final Set<String> ZERO = Set.of("EMPTY_LIST", "EMPTY_EXTRACTION");
  private final JdbcClient db;
  private final ObjectMapper json;

  public SourceIssues(JdbcClient db, ObjectMapper json) {
    this.db = db;
    this.json = json;
  }

  static boolean needsReview(String code) {
    return code != null
        && (ZERO.contains(code) || "ACCESS_BLOCKED".equals(code) || "CANCELLED".equals(code));
  }

  public void open(UUID collection, UUID project, UUID link, String code) {
    var issue = UUID.randomUUID();
    int created =
        db.sql(
                """
                INSERT INTO source_issue(issue_id,project_id,project_source_id,code,recheck_allowed,evidence,occurred_at)
                VALUES(?,?,?,?,?,jsonb_build_object('collection_job_id',CAST(? AS text)),clock_timestamp())
                ON CONFLICT (project_source_id,code) WHERE resolved_at IS NULL DO NOTHING
                """)
            .params(issue, project, link, code, ZERO.contains(code), collection)
            .update();
    if (created == 1 && ZERO.contains(code)) {
      db.sql(
              """
              INSERT INTO issue_notification(issue_id)
              SELECT ? FROM project WHERE project_id=? AND email_enabled
              """)
          .params(issue, project)
          .update();
    }
  }

  void recordFailure(UUID collection, UUID job, UUID link, JsonNode error, JsonNode notice) {
    var failure = RepairEvidence.from(link, error, notice);
    if (failure == null) return;
    var evidence =
        json.createObjectNode()
            .put("collection_job_id", collection.toString())
            .put("source_job_id", job.toString())
            .put("scope", failure.scope())
            .put("reported", notice != null);
    if (failure.stage() != null) evidence.put("stage", failure.stage());
    var ids = evidence.putArray("field_ids");
    for (var field : failure.fields()) ids.add(field);

    // 같은 회차에서는 명시적 통지가 완료 결과보다 정확하다. 이전 회차가 새 근거를 덮지 않는다.
    db.sql(
            """
            UPDATE source_issue i SET evidence=ev.data
            FROM job current_run JOIN outbox o ON o.job_id=current_run.job_id
            CROSS JOIN LATERAL jsonb_array_elements(o.payload->'payload'->'projects') target
            CROSS JOIN (SELECT CAST(? AS jsonb) AS data) ev
            WHERE current_run.job_id=? AND o.message_type='collection.execute'
              AND i.project_source_id=? AND i.code=? AND i.resolved_at IS NULL
              AND target->>'project_id'=i.project_id::text
              AND target->>'project_source_id'=i.project_source_id::text
              AND NOT EXISTS (
                SELECT 1 FROM jsonb_array_elements_text(ev.data->'field_ids') f(id)
                WHERE NOT EXISTS (SELECT 1 FROM jsonb_array_elements(target->'schema'->'fields') col
                                  WHERE col->>'field_id'=f.id))
              AND ((i.evidence->>'collection_job_id'=current_run.job_id::text
                    AND (i.evidence->>'source_job_id' IS NULL
                         OR (ev.data->>'reported'='true' AND i.evidence->>'reported'='false')))
                OR EXISTS (SELECT 1 FROM job previous_run
                           WHERE previous_run.job_id::text=i.evidence->>'collection_job_id'
                             AND (previous_run.created_at<current_run.created_at
                                 OR EXISTS(SELECT 1 FROM source_repair d WHERE d.collection_job_id=previous_run.job_id
                                   AND d.recovery_job_id=current_run.job_id))))
            """)
        .params(evidence.toString(), collection, link, error.get("code").stringValue())
        .update();
  }

  void resolveTransientFailure(UUID collection, UUID link) {
    db.sql(
            """
            UPDATE source_issue i SET resolved_at=clock_timestamp() FROM collection_retry r
            WHERE r.retry_job_id=:run AND i.project_source_id=:link AND i.resolved_at IS NULL
              AND i.evidence->>'collection_job_id'=r.original_job_id::text
              AND i.code IN (:codes)
            """)
        .param("run", collection)
        .param("link", link)
        .param("codes", CollectionRetries.TRANSIENT)
        .update();
  }

  // 같은 회차의 다른 연결이 끝나도 이전에 관찰한 0건 문제를 지우지 않는다.
  void resolveEarlierZeros(UUID collection, UUID link, boolean extracted) {
    db.sql(
            """
            UPDATE source_issue i SET resolved_at=clock_timestamp()
            FROM job earlier, job current_run, job_project_result r
            WHERE i.project_source_id=? AND i.resolved_at IS NULL
              AND i.evidence->>'collection_job_id'=earlier.job_id::text
              AND current_run.job_id=? AND current_run.job_id<>earlier.job_id
              AND (current_run.created_at>earlier.created_at OR EXISTS (
                SELECT 1 FROM job_execution_link l JOIN job m ON m.job_id=l.request_job_id
                JOIN source_recheck q ON q.job_id=m.parent_job_id
                WHERE l.collection_job_id=current_run.job_id AND l.project_source_id=i.project_source_id
                  AND q.issue_id=i.issue_id AND m.job_type='MANUAL'))
              AND NOT EXISTS(SELECT 1 FROM analysis a WHERE a.analysis_id=current_run.analysis_id AND a.mode='RECHECK_SOURCE')
              AND r.job_id=current_run.job_id AND r.project_source_id=i.project_source_id
              AND ((i.code='EMPTY_LIST' AND r.list_item_count>0)
                OR (i.code='EMPTY_EXTRACTION' AND ?))
            """)
        .params(link, collection, extracted)
        .update();
  }
}
