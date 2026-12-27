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
      var deletes = new ArrayList<String>();
      var s3 = mock(S3Client.class);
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
      assertThat(deletes).containsExactlyInAnyOrder(original, resultKey, prefix + "detail/0.html");
      assertThat(objects)
          .containsOnlyKeys(rewrite, prefix + "list/0.html", prefix + "detail/1.html");
      assertThat(cleaner.cleanOne()).isFalse();
      return Map.of("deletedObjects", withinWindow);
    });
  }

  private JsonNode ref(String key) {
    return json.createObjectNode().put("bucket", bucket).put("key", key);
  }
}
