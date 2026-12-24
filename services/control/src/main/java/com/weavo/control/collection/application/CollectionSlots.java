package com.weavo.control.collection.application;

import com.weavo.worker.infrastructure.messaging.MessageValidation;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;

/** 수집을 발행하기 전의 정기 신호는 작업 ID 대신 공유 출처와 예정 시각으로 식별한다. */
@Service
public class CollectionSlots {
  private final JdbcClient db;
  private final ManualExecution execution;

  public CollectionSlots(JdbcClient db, ManualExecution execution) {
    this.db = db;
    this.execution = execution;
  }

  @Transactional
  public boolean receive(JsonNode event) {
    if (event == null
        || !event.path("format_version").isIntegralNumber()
        || !event.get("format_version").canConvertToInt()
        || event.get("format_version").intValue() != 1
        || !"collection.schedule.triggered".equals(event.path("event_type").asString("")))
      throw new IllegalArgumentException("Invalid schedule signal");
    var payload = event.path("payload");
    MessageValidation.uuid(payload.get("source_id"), "$.payload.source_id", false);
    MessageValidation.timestamp(payload.get("scheduled_at"), "$.payload.scheduled_at", false);
    var source = UUID.fromString(payload.get("source_id").stringValue());
    var instant = Instant.parse(payload.get("scheduled_at").stringValue());
    var shared =
        db.sql("SELECT status FROM shared_source WHERE source_id=? FOR UPDATE")
            .param(source)
            .query(String.class)
            .optional();
    boolean active =
        shared.filter("ACTIVE"::equals).isPresent()
            && db.sql(
                    """
                    SELECT EXISTS(SELECT 1 FROM project_source s JOIN project p USING(project_id)
                      WHERE s.source_id=? AND s.status='ACTIVE' AND p.status NOT IN ('DELETING','DELETE_FAILED'))
                    """)
                .param(source)
                .query(Boolean.class)
                .single();
    int inserted =
        db.sql(
                """
                INSERT INTO collection_schedule_slot(source_id,scheduled_at,ignored)
                VALUES (?,?,?) ON CONFLICT(source_id,scheduled_at) DO NOTHING
                """)
            .params(source, Timestamp.from(instant), !active)
            .update();
    if (inserted == 0 || !active) return false;
    var busy = execution.busyCollection(source);
    if (busy != null) joinIfCovered(source, busy);
    return true;
  }

  boolean pending(UUID source) {
    return db.sql(
            """
            SELECT EXISTS(SELECT 1 FROM collection_schedule_slot
              WHERE source_id=? AND collection_job_id IS NULL AND NOT ignored)
            """)
        .param(source)
        .query(Boolean.class)
        .single();
  }

  // 한 연결이라도 기존 회차에 없으면 현재 수집과 필요한 적재가 끝난 뒤 처리한다.
  void joinIfCovered(UUID source, UUID job) {
    if (db.sql(
            "SELECT EXISTS(SELECT 1 FROM outbox WHERE job_id=? AND payload->'payload'->>'execution_reason'='REVISION')")
        .param(job)
        .query(Boolean.class)
        .single()) return;
    boolean missing =
        db.sql(
                """
                SELECT EXISTS(SELECT 1 FROM project_source s JOIN project p USING(project_id)
                  WHERE s.source_id=? AND s.status='ACTIVE' AND p.status NOT IN ('DELETING','DELETE_FAILED')
                    AND NOT EXISTS (SELECT 1 FROM job_project_result r
                      WHERE r.job_id=? AND r.project_source_id=s.project_source_id))
                """)
            .params(source, job)
            .query(Boolean.class)
            .single();
    if (!missing) attach(source, job);
  }

  void attach(UUID source, UUID job) {
    db.sql(
            """
            UPDATE collection_schedule_slot SET collection_job_id=?
            WHERE source_id=? AND collection_job_id IS NULL AND NOT ignored
            """)
        .params(job, source)
        .update();
  }

  void ignore(UUID source) {
    db.sql(
            """
            UPDATE collection_schedule_slot SET ignored=true
            WHERE source_id=? AND collection_job_id IS NULL AND NOT ignored
            """)
        .param(source)
        .update();
  }
}
