package com.weavo.control.collection.application;

import static com.weavo.worker.infrastructure.messaging.MessageValidation.invalid;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import software.amazon.awssdk.services.s3.S3Client;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** 수집 결과 트랜잭션에서는 참조만 예약한다. 원문 조회는 커밋 후 별도 작업에서 수행한다. */
@Component
public class FieldFailureEvidence {
  private static final Pattern KEY =
      Pattern.compile(
          "^failures/(CRAWLER|INGESTION)/([0-9a-f-]{36})/([0-9a-f-]{36})/([0-9a-f-]{36})/([0-9a-f-]{36})/(0|[1-9][0-9]{0,8})[.]json$");
  private final JdbcClient db;
  private final ObjectMapper json;
  private final ObjectProvider<S3Client> clients;
  private final String bucket;

  public FieldFailureEvidence(
      JdbcClient db,
      ObjectMapper json,
      ObjectProvider<S3Client> clients,
      @Value("${weavo.aws.bucket:${WEAVO_S3_BUCKET:weavo-local-artifacts}}") String bucket) {
    this.db = db;
    this.json = json;
    this.clients = clients;
    this.bucket = bucket;
  }

  @Transactional(propagation = Propagation.MANDATORY)
  public void register(UUID job, UUID link, JsonNode error) {
    for (var item : error.path("failure_evidence")) {
      var ref = item.path("ref");
      var key = ref.path("key").asString("");
      var path = KEY.matcher(key);
      if (!path.matches()
          || !bucket.equals(ref.path("bucket").asString(""))
          || !job.toString().equals(path.group(2))
          || !link.toString().equals(path.group(4))
          || !path.group(4).equals(item.path("project_source_id").asString(""))
          || !path.group(5).equals(item.path("field_id").asString("")))
        invalid("failure_evidence.ref");
      var attempt = UUID.fromString(path.group(3));
      var field = UUID.fromString(path.group(5));
      if (attempt.version() != 4
          || !attempt.toString().equals(path.group(3))
          || !field.toString().equals(path.group(5))) invalid("failure_evidence.ref");
      var expiry = Instant.parse(item.path("expires_at").asString());
      if (expiry.isAfter(Instant.now().plus(7, ChronoUnit.DAYS).plusSeconds(60)))
        invalid("failure_evidence.expires_at");
      int matched =
          db.sql(
                  """
                  INSERT INTO field_failure_evidence(object_key,job_id,project_source_id,field_id,expires_at)
                  SELECT :key,j.job_id,s.project_source_id,:field,:expiry
                  FROM job j JOIN job_project_result r USING(job_id)
                  JOIN project_source s USING(project_source_id)
                  JOIN outbox o ON o.job_id=j.job_id
                  CROSS JOIN LATERAL (SELECT o.payload->'payload' AS body) command
                  CROSS JOIN LATERAL jsonb_array_elements(CASE WHEN j.job_type='COLLECTION'
                    THEN body->'projects' ELSE jsonb_build_array(body) END) target
                  WHERE j.job_id=:job AND s.project_source_id=:link
                    AND target->>'project_id'=s.project_id::text AND target->>'project_source_id'=s.project_source_id::text
                    AND ((j.job_type='COLLECTION' AND o.message_type='collection.execute'
                            AND :service='CRAWLER' AND j.active_attempt_id=:attempt)
                      OR (j.job_type='INGESTION' AND o.message_type='ingestion.execute' AND :service='INGESTION'))
                    AND EXISTS (SELECT 1 FROM jsonb_array_elements(target->'schema'->'fields') f
                                 WHERE f->>'field_id'=CAST(:field AS text))
                  ON CONFLICT (object_key) DO UPDATE SET object_key=excluded.object_key
                  WHERE field_failure_evidence.expires_at=excluded.expires_at
                  """)
              .param("key", key)
              .param("job", job)
              .param("link", link)
              .param("field", field)
              .param("service", path.group(1))
              .param("attempt", attempt)
              .param("expiry", Timestamp.from(expiry))
              .update();
      if (matched != 1) invalid("failure_evidence.scope");
    }
  }

  private record Pending(String key, UUID project, Instant expires) {}

  /** 한 번에 하나씩 선점한다. 실패 시 다음 주기에서 재시도하며 다른 객체의 조회는 계속된다. */
  public boolean loadNext() {
    var work =
        db.sql(
                """
                UPDATE field_failure_evidence e SET next_attempt_at=clock_timestamp()+interval '1 minute'
                FROM (SELECT f.object_key,p.project_id FROM field_failure_evidence f JOIN project_source p USING(project_source_id)
                  WHERE f.raw_values IS NULL AND f.expires_at>clock_timestamp() AND f.next_attempt_at<=clock_timestamp()
                  ORDER BY f.next_attempt_at,f.object_key LIMIT 1 FOR UPDATE OF f SKIP LOCKED) pending
                WHERE e.object_key=pending.object_key RETURNING e.object_key,pending.project_id,e.expires_at
                """)
            .query((r, n) ->
                new Pending(
                    r.getString(1), r.getObject(2, UUID.class), r.getTimestamp(3).toInstant()))
            .optional()
            .orElse(null);
    if (work == null) return false;
    var bytes = clients.getObject().getObjectAsBytes(r -> r.bucket(bucket).key(work.key()));
    var body = json.readTree(bytes.asByteArray());
    var path = KEY.matcher(work.key());
    if (!path.matches()) invalid("failure_evidence.ref");
    var observed = Instant.parse(body.path("observed_at").asString());
    var raw = body.path("raw_values");
    if (body.path("format_version").asInt() != 1
        || !path.group(1).equals(body.path("reporting_service").asString(""))
        || !path.group(2).equals(body.path("job_id").asString(""))
        || !path.group(3).equals(body.path("attempt_id").asString(""))
        || !work.project().toString().equals(body.path("project_id").asString(""))
        || !path.group(4).equals(body.path("project_source_id").asString(""))
        || !path.group(5).equals(body.path("field_id").asString(""))
        || !body.path("failure_index").isIntegralNumber()
        || !path.group(6).equals(body.path("failure_index").asString())
        // PostgreSQL stores microseconds while the worker may emit nanoseconds.
        || Duration.between(observed.plus(7, ChronoUnit.DAYS), work.expires())
                .abs()
                .compareTo(Duration.ofNanos(999))
            > 0
        || !raw.isArray()
        || raw.isEmpty()) invalid("failure_evidence.body");
    for (var value : raw) if (!value.isTextual()) invalid("failure_evidence.raw_values");
    db.sql(
            """
            UPDATE field_failure_evidence SET observed_at=?,raw_values=CAST(? AS jsonb)
            WHERE object_key=? AND raw_values IS NULL AND expires_at>clock_timestamp()
            """)
        .params(Timestamp.from(observed), raw.toString(), work.key())
        .update();
    return true;
  }

  public void expire() {
    // DB 원문은 S3 장애에도 보관 기간을 넘기지 않는다. 객체 삭제는 멱등하게 재시도한다.
    db.sql(
            """
            UPDATE field_failure_evidence SET raw_values=NULL,observed_at=NULL
            WHERE expires_at<=clock_timestamp() AND raw_values IS NOT NULL
            """)
        .update();
    var keys =
        db.sql(
                """
                UPDATE field_failure_evidence SET next_attempt_at=clock_timestamp()+interval '1 minute'
                WHERE object_key IN (SELECT object_key FROM field_failure_evidence
                  WHERE expires_at<=clock_timestamp() AND next_attempt_at<=clock_timestamp()
                  ORDER BY expires_at LIMIT 32 FOR UPDATE SKIP LOCKED)
                RETURNING object_key
                """)
            .query(String.class)
            .list();
    for (var key : keys) {
      clients.getObject().deleteObject(r -> r.bucket(bucket).key(key));
      db.sql(
              "DELETE FROM field_failure_evidence WHERE object_key=? AND expires_at<=clock_timestamp()")
          .param(key)
          .update();
    }
  }
}
