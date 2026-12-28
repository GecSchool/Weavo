package com.weavo.control.project.infrastructure;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.S3Object;
import tools.jackson.databind.ObjectMapper;

/** 일반 정리 작업에 등록되지 않은 미채택 시도와 실패 원본을 제한된 페이지 단위로 확인한다. */
@Component
@ConditionalOnProperty(
    name = "weavo.jobs.dispatch-enabled",
    havingValue = "true",
    matchIfMissing = true)
class ArtifactSweep {
  private static final Logger LOG = LoggerFactory.getLogger(ArtifactSweep.class);
  private static final String ID = "[0-9a-f-]{36}";
  private static final Pattern ATTEMPT =
      Pattern.compile(
          "^(?:collections/|analysis/"
              + ID
              + "/(?:jobs/|intermediate/"
              + ID
              + "/|revisions/[0-9]+/"
              + ID
              + "/))("
              + ID
              + ")/(?:attempts/)?("
              + ID
              + ")/.+$");
  private static final Pattern RAW =
      Pattern.compile(
          "^(?:analysis/"
              + ID
              + "/failures/"
              + ID
              + "|failures/(?:CRAWLER|INGESTION))/"
              + ID
              + "/"
              + ID
              + "/.+[.]json$");
  private static final List<String> PREFIXES = List.of("analysis/", "collections/", "failures/");
  private final S3Client s3;
  private final JdbcClient db;
  private final ObjectMapper json;
  private final String bucket;
  private final Duration retention;
  private int index;
  private String next;

  ArtifactSweep(
      S3Client s3,
      JdbcClient db,
      ObjectMapper json,
      @Value("${weavo.aws.bucket:${WEAVO_S3_BUCKET:weavo-local-artifacts}}") String bucket,
      @Value("${weavo.s3.redrive-retention-seconds}") long retention) {
    this.s3 = s3;
    this.db = db;
    this.json = json;
    this.bucket = bucket;
    this.retention = Duration.ofSeconds(Math.max(retention, Duration.ofDays(7).toSeconds()));
  }

  @Scheduled(fixedDelayString = "${weavo.s3.sweep-poll-ms:60000}")
  void poll() {
    var page =
        s3.listObjectsV2(
            r -> r.bucket(bucket).prefix(PREFIXES.get(index)).continuationToken(next).maxKeys(200));
    var now = Instant.now();
    for (var object : page.contents()) {
      try {
        check(object, now);
      } catch (RuntimeException failure) {
        LOG.warn("Artifact sweep deferred: {}", failure.getClass().getSimpleName());
      }
    }
    next = page.nextContinuationToken();
    if (next == null) index = (index + 1) % PREFIXES.size();
  }

  void check(S3Object object, Instant now) {
    var key = object.key();
    if (RAW.matcher(key).matches()) {
      // 샘플이 활성 상태여도 실패 원문은 관측 시각부터 7일까지만 유지한다.
      if (object.lastModified().isAfter(now.minus(6, ChronoUnit.DAYS))) return;
      var bytes = s3.getObjectAsBytes(r -> r.bucket(bucket).key(key));
      var body = json.readTree(bytes.asByteArray());
      var observed = Instant.parse(body.path("observed_at").asString());
      if (!observed.plus(7, ChronoUnit.DAYS).isAfter(now)) delete(key);
      return;
    }
    if (object.lastModified().isAfter(now.minus(retention))) return;
    var match = ATTEMPT.matcher(key);
    if (!match.matches()) return;
    var job = UUID.fromString(match.group(1));
    var attempt = UUID.fromString(match.group(2));
    // 이미 종료된 시도만 대상으로 삼는다. 채택 시도·활성 샘플·공유 스냅샷은 별도의 명시적 정리 경로를 사용한다.
    boolean orphan =
        db.sql(
                """
                SELECT EXISTS (
                  SELECT 1 FROM job j WHERE j.job_id=:job
                    AND j.status IN ('PARTIAL','SUCCEEDED','FAILED','CANCELLED')
                    AND j.completed_at<clock_timestamp()-:seconds*interval '1 second'
                    AND (j.run_deadline IS NULL OR j.run_deadline<=clock_timestamp())
                    AND j.active_attempt_id IS DISTINCT FROM :attempt
                    AND strpos(coalesce(j.accepted_result_ref->>'key',''),CAST(:attempt AS text))=0
                    AND NOT EXISTS (SELECT 1 FROM job child WHERE child.parent_job_id=j.job_id
                      AND (child.status IN ('RUNNING','QUEUED') OR child.run_deadline>clock_timestamp()))
                    AND NOT EXISTS (SELECT 1 FROM source_validation v WHERE v.result_job_id=j.job_id
                      AND v.result_attempt_id=:attempt)
                    AND NOT EXISTS (SELECT 1 FROM shared_source src WHERE src.source_id=j.source_id
                      AND strpos(src.latest_snapshot_ref->>'key',CAST(:attempt AS text))>0)
                    AND NOT EXISTS (SELECT 1 FROM project_artifact_cleanup c WHERE c.scope_id IN (j.job_id,j.analysis_id)
                      AND c.completed_at IS NULL)
                    AND NOT EXISTS (SELECT 1 FROM outbox o WHERE (o.job_id=j.job_id OR o.job_id IN
                      (SELECT child.job_id FROM job child WHERE child.parent_job_id=j.job_id))
                      AND strpos(o.payload::text,CAST(:attempt AS text))>0))
                """)
            .param("job", job)
            .param("attempt", attempt)
            .param("seconds", retention.toSeconds())
            .query(Boolean.class)
            .single();
    if (orphan) delete(key);
  }

  private void delete(String key) {
    s3.deleteObject(r -> r.bucket(bucket).key(key));
  }
}
