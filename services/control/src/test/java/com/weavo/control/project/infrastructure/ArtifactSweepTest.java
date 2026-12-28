package com.weavo.control.project.infrastructure;

import static org.mockito.Mockito.*;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import software.amazon.awssdk.core.ResponseBytes;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;
import software.amazon.awssdk.services.s3.model.S3Object;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest
@Transactional
class ArtifactSweepTest {
  @Autowired JdbcClient db;
  @Autowired ObjectMapper json;

  @Test
  void onlyRetiresUnadoptedAttemptsOnceReplayAndConsumptionEnd() {
    var client = mock(S3Client.class);
    var sweep = new ArtifactSweep(client, db, json, "test", 604800);
    var job = UUID.randomUUID();
    var adopted = UUID.randomUUID();
    var orphan = UUID.randomUUID();
    var now = Instant.now();
    var old = now.minus(Duration.ofDays(9));
    var root = "collections/" + job + "/attempts/";
    var active =
        S3Object.builder().key(root + adopted + "/manifest.json").lastModified(old).build();
    var stale = S3Object.builder().key(root + orphan + "/result.json").lastModified(old).build();
    db.sql(
            """
            INSERT INTO job(job_id,job_type,status,completed_at,active_attempt_id)
            VALUES(?,'COLLECTION','SUCCEEDED',clock_timestamp()-interval '9 days',?)
            """)
        .params(job, adopted)
        .update();
    db.sql(
            "INSERT INTO job(job_id,parent_job_id,job_type,status) VALUES(?,?,'INGESTION','RUNNING')")
        .params(UUID.randomUUID(), job)
        .update();
    sweep.check(stale, now);
    db.sql("UPDATE job SET status='SUCCEEDED' WHERE parent_job_id=?").param(job).update();
    sweep.check(active, now);
    verifyNoInteractions(client);
    sweep.check(stale, now);
    verify(client)
        .deleteObject(org.mockito.ArgumentMatchers.<Consumer<DeleteObjectRequest.Builder>>any());
  }

  @Test
  void rawEvidenceUsesObservedTimeEvenForAnApprovedAnalysis() {
    var client = mock(S3Client.class);
    var sweep = new ArtifactSweep(client, db, json, "test", 604800);
    var now = Instant.now();
    var old = now.minus(Duration.ofDays(7));
    var key =
        "analysis/"
            + UUID.randomUUID()
            + "/failures/"
            + UUID.randomUUID()
            + "/"
            + UUID.randomUUID()
            + "/"
            + UUID.randomUUID()
            + "/sample-0/field-"
            + UUID.randomUUID()
            + ".json";
    var obj = S3Object.builder().key(key).lastModified(old).build();
    when(client.getObjectAsBytes(
            org.mockito.ArgumentMatchers.<Consumer<GetObjectRequest.Builder>>any()))
        .thenReturn(
            ResponseBytes.fromByteArray(
                GetObjectResponse.builder().build(),
                json.writeValueAsBytes(
                    json.createObjectNode().put("observed_at", old.toString()))));
    sweep.check(obj, now.minusSeconds(1));
    verify(client, never())
        .deleteObject(org.mockito.ArgumentMatchers.<Consumer<DeleteObjectRequest.Builder>>any());
    sweep.check(obj, now);
    verify(client)
        .deleteObject(org.mockito.ArgumentMatchers.<Consumer<DeleteObjectRequest.Builder>>any());
  }
}
