package com.weavo.control.project;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import com.weavo.control.project.infrastructure.ArtifactCleanup;
import java.util.*;
import java.util.function.Consumer;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;
import software.amazon.awssdk.core.ResponseBytes;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.*;
import software.amazon.awssdk.services.s3.paginators.ListObjectsV2Iterable;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

public record ArtifactCleanupProbe(
    JdbcClient db, ObjectMapper json, TransactionTemplate tx, String bucket) {

  public Object retention(JsonNode in) {
    return tx.execute(state -> {
      state.setRollbackOnly();
      UUID cleanup = UUID.randomUUID(),
          job = UUID.randomUUID(),
          source = UUID.randomUUID(),
          attempt = UUID.randomUUID();
      UUID removed = UUID.randomUUID(), retained = UUID.randomUUID();
      String prefix = "collections/" + job + "/attempts/" + attempt + "/";
      String resultKey = prefix + "result.json";
      String original = prefix + "manifest.json";
      String rewrite = prefix + "rewrites/" + cleanup + "/manifest.json";
      var body =
          json.createObjectNode()
              .put("collection_job_id", job.toString())
              .put("attempt_id", attempt.toString())
              .put("source_id", source.toString());
      var page = body.putArray("list_snapshots").addObject();
      page.set("object_ref", ref(prefix + "list/0.html"));
      var item = page.putArray("items").addObject();
      item.putArray("source_urls")
          .addObject()
          .put("project_source_id", removed.toString())
          .putNull("source_url");
      item.withArray("source_urls")
          .addObject()
          .put("project_source_id", retained.toString())
          .putNull("source_url");
      item.putArray("failed_project_source_ids").add(removed.toString());
      var removedDetail = item.putArray("details").addObject();
      removedDetail.set("object_ref", ref(prefix + "detail/0.html"));
      removedDetail.putArray("consumers").addObject().put("project_source_id", removed.toString());
      var keptDetail = item.withArray("details").addObject();
      keptDetail.set("object_ref", ref(prefix + "detail/1.html"));
      keptDetail.putArray("consumers").addObject().put("project_source_id", retained.toString());

      var objects = new LinkedHashMap<String, byte[]>();
      objects.put(original, json.writeValueAsBytes(body));
      var result = json.createObjectNode();
      result.putObject("payload").set("snapshot_ref", ref(original));
      objects.put(resultKey, json.writeValueAsBytes(result));
      for (String key :
          List.of(prefix + "list/0.html", prefix + "detail/0.html", prefix + "detail/1.html"))
        objects.put(key, new byte[] {1});
      var staleAttempt = "collections/" + job + "/attempts/" + UUID.randomUUID() + "/";
      String evidence =
          "failures/CRAWLER/"
              + job
              + "/"
              + attempt
              + "/"
              + removed
              + "/"
              + UUID.randomUUID()
              + "/0.json";
      String retainedEvidence =
          "failures/CRAWLER/"
              + job
              + "/"
              + attempt
              + "/"
              + retained
              + "/"
              + UUID.randomUUID()
              + "/0.json";
      objects.put(staleAttempt + "result.json", new byte[] {1});
      objects.put(staleAttempt + "list/0.html", new byte[] {1});
      objects.put(evidence, new byte[] {1});
      objects.put(retainedEvidence, new byte[] {1});
      var deletes = new ArrayList<String>();
      var s3 = mock(S3Client.class);
      listObjects(s3, objects.keySet());
      doAnswer(
              call -> {
                var request = GetObjectRequest.builder();
                call.<Consumer<GetObjectRequest.Builder>>getArgument(0).accept(request);
                var key = request.build().key();
                return ResponseBytes.fromByteArray(
                    GetObjectResponse.builder().build(), objects.get(key));
              })
          .when(s3)
          .getObjectAsBytes(org.mockito.ArgumentMatchers.<Consumer<GetObjectRequest.Builder>>any());
      doAnswer(
              call -> {
                var request = PutObjectRequest.builder();
                call.<Consumer<PutObjectRequest.Builder>>getArgument(0).accept(request);
                assertThat(request.build().ifNoneMatch()).isEqualTo("*");
                RequestBody content = call.getArgument(1);
                try (var stream = content.contentStreamProvider().newStream()) {
                  assertThat(objects.putIfAbsent(request.build().key(), stream.readAllBytes()))
                      .isNull();
                }
                return PutObjectResponse.builder().build();
              })
          .when(s3)
          .putObject(
              org.mockito.ArgumentMatchers.<Consumer<PutObjectRequest.Builder>>any(),
              any(RequestBody.class));
      doAnswer(
              call -> {
                var request = DeleteObjectRequest.builder();
                call.<Consumer<DeleteObjectRequest.Builder>>getArgument(0).accept(request);
                deletes.add(request.build().key());
                objects.remove(request.build().key());
                return DeleteObjectResponse.builder().build();
              })
          .when(s3)
          .deleteObject(org.mockito.ArgumentMatchers.<Consumer<DeleteObjectRequest.Builder>>any());
      var beans = new StaticListableBeanFactory(Map.of("s3", s3));
      var cleaner =
          new ArtifactCleanup(
              db,
              tx,
              json,
              beans.getBeanProvider(S3Client.class),
              bucket,
              60,
              mock(com.weavo.control.project.application.ProjectDeletions.class));
      db.sql("INSERT INTO job(job_id,job_type,status) VALUES(?,'PROJECT_DELETE','SUCCEEDED')")
          .param(cleanup)
          .update();
      db.sql(
              "INSERT INTO shared_source(source_id,list_url,navigation_revision,list_navigation_rules,status,latest_snapshot_ref) VALUES(?,'https://shared.example',1,'{}','ACTIVE',CAST(? AS jsonb))")
          .params(source, ref(original).toString())
          .update();
      db.sql(
              "INSERT INTO job(job_id,job_type,status,source_id,accepted_result_ref) VALUES(?,'COLLECTION','SUCCEEDED',?,CAST(? AS jsonb))")
          .params(job, source, ref(resultKey).toString())
          .update();
      db.sql(
              "INSERT INTO project_artifact_cleanup(cleanup_job_id,scope_id,kind,removed_links) VALUES(?,?,'COLLECTION',CAST(? AS jsonb))")
          .params(cleanup, job, json.writeValueAsString(List.of(removed)))
          .update();
      assertThat(cleaner.cleanOne()).isFalse();
      int withinWindow = deletes.size();
      db.sql(
              "UPDATE project_artifact_cleanup SET queued_at=clock_timestamp()-interval '61 seconds' WHERE cleanup_job_id=?")
          .param(cleanup)
          .update();
      assertThat(cleaner.cleanOne()).isTrue();
      assertThat(deletes).isEmpty();
      var current =
          db.sql("SELECT latest_snapshot_ref->>'key' FROM shared_source WHERE source_id=?")
              .param(source)
              .query(String.class)
              .single();
      assertThat(current).isEqualTo(rewrite);
      var rewritten = json.readTree(objects.get(rewrite));
      var retainedItem = rewritten.at("/list_snapshots/0/items/0");
      assertThat(retainedItem.path("source_urls").size()).isOne();
      assertThat(retainedItem.at("/source_urls/0/project_source_id").stringValue())
          .isEqualTo(retained.toString());
      assertThat(retainedItem.path("failed_project_source_ids").isEmpty()).isTrue();
      assertThat(retainedItem.at("/details/0/consumers/0/project_source_id").stringValue())
          .isEqualTo(retained.toString());
      assertThat(cleaner.cleanOne()).isTrue();
      assertThat(deletes)
          .containsExactlyInAnyOrder(
              original,
              resultKey,
              prefix + "detail/0.html",
              staleAttempt + "result.json",
              staleAttempt + "list/0.html",
              evidence);
      assertThat(objects)
          .containsOnlyKeys(
              rewrite, prefix + "list/0.html", prefix + "detail/1.html", retainedEvidence);
      assertThat(cleaner.cleanOne()).isFalse();
      return Map.of("deletedObjects", withinWindow);
    });
  }

  public void verifyIndependentRetry() {
    tx.executeWithoutResult(state -> {
      state.setRollbackOnly();
      var cleanup = UUID.randomUUID();
      var failed = UUID.randomUUID();
      var next = UUID.randomUUID();
      var s3 = mock(S3Client.class);
      listObjects(s3, Set.of());
      when(s3.getObjectAsBytes(
              org.mockito.ArgumentMatchers.<Consumer<GetObjectRequest.Builder>>any()))
          .thenThrow(NoSuchKeyException.builder().message("Missing fixture").build());
      var beans = new StaticListableBeanFactory(Map.of("s3", s3));
      var cleaner =
          new ArtifactCleanup(
              db,
              tx,
              json,
              beans.getBeanProvider(S3Client.class),
              bucket,
              60,
              mock(com.weavo.control.project.application.ProjectDeletions.class));
      db.sql(
              "INSERT INTO job(job_id,job_type,status) VALUES(?,'PROJECT_DELETE','RUNNING'),"
                  + "(?,'COLLECTION','SUCCEEDED'),(?,'COLLECTION','SUCCEEDED')")
          .params(cleanup, failed, next)
          .update();
      db.sql("UPDATE job SET accepted_result_ref=CAST(? AS jsonb) WHERE job_id=?")
          .params(
              ref("collections/" + failed + "/attempts/" + UUID.randomUUID() + "/result.json")
                  .toString(),
              failed)
          .update();
      db.sql(
              """
              INSERT INTO project_artifact_cleanup(cleanup_job_id,scope_id,kind,removed_links,queued_at)
              VALUES(?,?,'COLLECTION','[]',clock_timestamp()-interval '62 seconds'),
                    (?,?,'COLLECTION','[]',clock_timestamp()-interval '61 seconds')
              """)
          .params(cleanup, failed, cleanup, next)
          .update();
      assertThat(cleaner.cleanOne()).isTrue();
      assertThat(cleaner.cleanOne()).isTrue();
      assertThat(
              db.sql(
                      """
                      SELECT scope_id FROM project_artifact_cleanup WHERE cleanup_job_id=? AND completed_at IS NOT NULL
                      """)
                  .param(cleanup)
                  .query(UUID.class)
                  .list())
          .containsExactly(next);
      assertThat(
              db.sql(
                      """
                      SELECT next_attempt_at>clock_timestamp() FROM project_artifact_cleanup WHERE cleanup_job_id=? AND scope_id=?
                      """)
                  .params(cleanup, failed)
                  .query(Boolean.class)
                  .single())
          .isTrue();
    });
  }

  public void removesSharedAnalysisEvidenceOnlyForDeletedSources() {
    tx.executeWithoutResult(state -> {
      state.setRollbackOnly();
      var cleanup = UUID.randomUUID();
      var analysis = UUID.randomUUID();
      var deleted = UUID.randomUUID();
      var retained = UUID.randomUUID();
      var aggregate = UUID.randomUUID();
      var otherJob = UUID.randomUUID();
      var attempt = UUID.randomUUID();
      String prefix = "analysis/" + analysis + "/";
      String deletedSample =
          prefix + "revisions/1/" + deleted + "/" + aggregate + "/" + attempt + "/sample.json";
      String deletedFailure =
          prefix + "failures/" + deleted + "/" + aggregate + "/" + attempt + "/sample-0/field.json";
      String deletedIntermediate =
          prefix + "intermediate/" + deleted + "/" + aggregate + "/" + attempt + "/result.json";
      String retainedSample =
          prefix + "revisions/1/" + retained + "/" + aggregate + "/" + attempt + "/sample.json";
      String aggregateResult =
          prefix + "jobs/" + aggregate + "/attempts/" + attempt + "/result.json";
      String otherResult = prefix + "jobs/" + otherJob + "/attempts/" + attempt + "/result.json";
      var keys =
          new HashSet<>(
              List.of(
                  deletedSample,
                  deletedFailure,
                  deletedIntermediate,
                  retainedSample,
                  aggregateResult,
                  otherResult));
      var s3 = mock(S3Client.class);
      listObjects(s3, keys);
      doAnswer(
              call -> {
                var request = DeleteObjectRequest.builder();
                call.<Consumer<DeleteObjectRequest.Builder>>getArgument(0).accept(request);
                keys.remove(request.build().key());
                return DeleteObjectResponse.builder().build();
              })
          .when(s3)
          .deleteObject(org.mockito.ArgumentMatchers.<Consumer<DeleteObjectRequest.Builder>>any());
      var beans = new StaticListableBeanFactory(Map.of("s3", s3));
      var cleaner =
          new ArtifactCleanup(
              db,
              tx,
              json,
              beans.getBeanProvider(S3Client.class),
              bucket,
              60,
              mock(com.weavo.control.project.application.ProjectDeletions.class));

      db.sql("INSERT INTO job(job_id,job_type,status) VALUES(?,'PROJECT_DELETE','RUNNING')")
          .param(cleanup)
          .update();
      db.sql(
              """
              INSERT INTO job(job_id,analysis_id,job_type,status,accepted_result_ref)
              VALUES(?,?,'ANALYSIS','SUCCEEDED',CAST(? AS jsonb)),(?,?,'ANALYSIS','SUCCEEDED',CAST(? AS jsonb))
              """)
          .params(
              aggregate,
              analysis,
              ref(aggregateResult).toString(),
              otherJob,
              analysis,
              ref(otherResult).toString())
          .update();
      db.sql(
              """
              INSERT INTO job_project_result(job_id,project_source_id,status)
              VALUES(?,?,'SUCCEEDED'),(?,?,'SUCCEEDED'),(?,?,'SUCCEEDED')
              """)
          .params(aggregate, deleted, aggregate, retained, otherJob, retained)
          .update();
      db.sql(
              """
              INSERT INTO project_artifact_cleanup(cleanup_job_id,scope_id,kind,removed_links,queued_at)
              VALUES(?,?,'ANALYSIS',CAST(? AS jsonb),clock_timestamp()-interval '61 seconds')
              """)
          .params(cleanup, analysis, json.writeValueAsString(List.of(deleted)))
          .update();

      assertThat(cleaner.cleanOne()).isTrue();
      assertThat(keys).containsExactlyInAnyOrder(retainedSample, otherResult);
      assertThat(
              db.sql(
                      """
                      SELECT job_id FROM job WHERE analysis_id=? AND accepted_result_ref IS NOT NULL
                      """)
                  .param(analysis)
                  .query(UUID.class)
                  .list())
          .containsExactly(otherJob);
      assertThat(cleaner.cleanOne()).isFalse();
    });
  }

  public static void listObjects(S3Client s3, Set<String> keys) {
    when(s3.listObjectsV2Paginator(
            org.mockito.ArgumentMatchers.<Consumer<ListObjectsV2Request.Builder>>any()))
        .thenAnswer(call -> {
          var builder = ListObjectsV2Request.builder();
          call.<Consumer<ListObjectsV2Request.Builder>>getArgument(0).accept(builder);
          return new ListObjectsV2Iterable(s3, builder.build());
        });
    when(s3.listObjectsV2(any(ListObjectsV2Request.class)))
        .thenAnswer(call -> {
          var request = call.<ListObjectsV2Request>getArgument(0);
          return ListObjectsV2Response.builder()
              .isTruncated(false)
              .contents(
                  keys.stream()
                      .filter(key -> key.startsWith(request.prefix()))
                      .map(key -> S3Object.builder().key(key).build())
                      .toList())
              .build();
        });
  }

  private JsonNode ref(String key) {
    return json.createObjectNode().put("bucket", bucket).put("key", key);
  }
}
