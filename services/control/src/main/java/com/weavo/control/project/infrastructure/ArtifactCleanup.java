package com.weavo.control.project.infrastructure;

import java.util.*;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.S3Exception;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;

@Component
public class ArtifactCleanup {
  private final JdbcClient db;
  private final TransactionTemplate transactions;
  private final ObjectMapper json;
  private final ObjectProvider<S3Client> clients;
  private final String bucket;
  private final long retention;
  private final com.weavo.control.project.application.ProjectDeletions deletions;

  public ArtifactCleanup(
      JdbcClient db,
      TransactionTemplate transactions,
      ObjectMapper json,
      ObjectProvider<S3Client> clients,
      @Value("${weavo.aws.bucket:${WEAVO_S3_BUCKET:weavo-local-artifacts}}") String bucket,
      @Value("${weavo.s3.redrive-retention-seconds:${WEAVO_S3_REDRIVE_RETENTION_SECONDS:0}}")
          long retention,
      com.weavo.control.project.application.ProjectDeletions deletions) {
    this.db = db;
    this.transactions = transactions;
    this.json = json;
    this.clients = clients;
    this.bucket = bucket;
    this.retention = retention;
    this.deletions = deletions;
  }

  @Scheduled(fixedDelayString = "${weavo.s3.cleanup-poll-ms:60000}")
  public void poll() {
    try {
      for (int count = 0; count < 8 && cleanOne(); count++) {
        /* small batches */
      }
    } catch (RuntimeException failure) {
      LoggerFactory.getLogger(ArtifactCleanup.class)
          .warn("Artifact cleanup postponed: {}", failure.getClass().getSimpleName());
    }
  }

  private record Task(UUID job, UUID scope, String kind, JsonNode removed, JsonNode obsolete) {}

  private record Collection(UUID source, JsonNode result) {}

  public boolean cleanOne() {
    if (retention <= 0) return false;
    return Boolean.TRUE.equals(
        transactions.execute(tx -> {
          var work =
              db.sql(
                      """
                      SELECT c.cleanup_job_id,c.scope_id,c.kind,c.removed_links::text,c.obsolete_keys::text
                      FROM project_artifact_cleanup c
                      WHERE c.completed_at IS NULL AND c.queued_at <= clock_timestamp() - ? * interval '1 second'
                        AND NOT EXISTS (SELECT 1 FROM job j WHERE (j.job_id=c.scope_id OR j.parent_job_id=c.scope_id OR j.analysis_id=c.scope_id)
                              AND (j.status IN ('QUEUED','RUNNING') OR j.run_deadline>clock_timestamp()))
                      ORDER BY c.queued_at,c.cleanup_job_id,c.scope_id LIMIT 1 FOR UPDATE OF c SKIP LOCKED
                      """)
                  .param(retention)
                  .query((r, n) ->
                      new Task(
                          r.getObject(1, UUID.class),
                          r.getObject(2, UUID.class),
                          r.getString(3),
                          json.readTree(r.getString(4)),
                          r.getString(5) == null ? null : json.readTree(r.getString(5))))
                  .optional()
                  .orElse(null);
          if (work == null) return false;
          if (work.kind().equals("ANALYSIS")) return cleanAnalysis(work);
          if (work.obsolete() == null) rewrite(work);
          else {
            for (var key : work.obsolete()) delete(key.stringValue());
            complete(work);
          }
          return true;
        }));
  }

  private boolean cleanAnalysis(Task work) {
    String prefix = "analysis/" + work.scope() + "/";
    if (db.sql(
            """
            SELECT EXISTS(SELECT 1 FROM outbox o JOIN job j USING(job_id)
              WHERE j.status IN ('QUEUED','RUNNING') AND o.payload::text LIKE ?)
            """)
        .param("%" + prefix + "%")
        .query(Boolean.class)
        .single()) return false;
    var s3 = clients.getObject();
    for (var page : s3.listObjectsV2Paginator(r -> r.bucket(bucket).prefix(prefix))) {
      for (var object : page.contents()) if (object.key().startsWith(prefix)) delete(object.key());
    }
    complete(work);
    return true;
  }

  private void rewrite(Task work) {
    var collection =
        db.sql("SELECT source_id,accepted_result_ref::text FROM job WHERE job_id=? FOR UPDATE")
            .param(work.scope())
            .query((r, n) ->
                new Collection(
                    r.getObject(1, UUID.class),
                    r.getString(2) == null ? json.nullNode() : json.readTree(r.getString(2))))
            .single();
    var latest =
        db.sql("SELECT latest_snapshot_ref::text FROM shared_source WHERE source_id=? FOR UPDATE")
            .param(collection.source())
            .query(
                (r, n) -> r.getString(1) == null ? json.nullNode() : json.readTree(r.getString(1)))
            .optional()
            .orElse(json.nullNode());
    var cursor =
        db.sql("SELECT manifest_key FROM collection_snapshot_cleanup WHERE collection_job_id=?")
            .param(work.scope())
            .query((r, n) -> json.createObjectNode().put("key", r.getString(1)))
            .optional();
    String resultKey =
        collection.result().isNull()
            ? null
            : objectKey(collection.result(), "collections/" + work.scope() + "/attempts/");
    String oldKey;
    if (cursor.isPresent()) oldKey = cursor.get().path("key").asText(null);
    else if (resultKey == null) oldKey = null;
    else {
      var manifest = read(resultKey).at("/payload/snapshot_ref");
      oldKey = manifest.isNull() ? null : objectKey(manifest, attemptPrefix(resultKey));
    }
    if (oldKey == null) {
      if (resultKey != null) {
        clearResult(work);
        obsolete(work, Set.of(resultKey));
      } else complete(work);
      return;
    }
    String prefix = attemptPrefix(oldKey);
    if (!prefix.startsWith("collections/" + work.scope() + "/attempts/"))
      throw new IllegalStateException("Invalid collection scope");
    var original = read(oldKey);
    if (!work.scope().toString().equals(original.path("collection_job_id").asText(""))
        || collection.source() == null
        || !collection.source().toString().equals(original.path("source_id").asText("")))
      throw new IllegalStateException("Invalid manifest scope");
    var selected = new HashSet<String>();
    work.removed().forEach(id -> selected.add(id.stringValue()));
    var clean = original.deepCopy();
    filter(clean, selected);
    var unused = objects(original, prefix);
    unused.removeAll(objects(clean, prefix));
    String nextKey = null;
    if (!clean.path("list_snapshots").isEmpty()) {
      nextKey = prefix + "rewrites/" + work.job() + "/manifest.json";
      writeOnce(nextKey, clean);
    }
    var ref =
        nextKey == null
            ? null
            : json.createObjectNode().put("bucket", bucket).put("key", nextKey).toString();
    if (!latest.isNull()
        && bucket.equals(latest.path("bucket").asText(""))
        && oldKey.equals(latest.path("key").asText(""))) {
      db.sql("UPDATE shared_source SET latest_snapshot_ref=CAST(? AS jsonb) WHERE source_id=?")
          .params(ref, collection.source())
          .update();
    }
    db.sql(
            """
            INSERT INTO collection_snapshot_cleanup(collection_job_id,manifest_key) VALUES(?,?)
            ON CONFLICT(collection_job_id) DO UPDATE SET manifest_key=excluded.manifest_key
            """)
        .params(work.scope(), nextKey)
        .update();
    unused.add(oldKey);
    if (resultKey != null) {
      unused.add(resultKey);
      clearResult(work);
    }
    obsolete(work, unused);
  }

  private static String attemptPrefix(String key) {
    var match =
        java.util.regex.Pattern.compile("^(collections/[0-9a-f-]{36}/attempts/[0-9a-f-]{36}/)")
            .matcher(key);
    if (!match.find()) throw new IllegalStateException("Invalid attempt path");
    return match.group(1);
  }

  private void clearResult(Task work) {
    db.sql("UPDATE job SET accepted_result_ref=NULL WHERE job_id=?").param(work.scope()).update();
  }

  static void filter(JsonNode manifest, Set<String> selected) {
    var lists = (ArrayNode) manifest.get("list_snapshots");
    for (int page = lists.size() - 1; page >= 0; page--) {
      var items = (ArrayNode) lists.get(page).get("items");
      for (int i = items.size() - 1; i >= 0; i--) {
        var item = items.get(i);
        var urls = (ArrayNode) item.get("source_urls");
        removeLinks(urls, selected, false);
        var details = (ArrayNode) item.get("details");
        for (int j = details.size() - 1; j >= 0; j--) {
          var consumers = (ArrayNode) details.get(j).get("consumers");
          removeLinks(consumers, selected, false);
          if (consumers.isEmpty()) details.remove(j);
        }
        if (item.get("failed_project_source_ids") instanceof ArrayNode failed)
          removeLinks(failed, selected, true);
        if (urls.isEmpty()) items.remove(i);
      }
      if (items.isEmpty()) lists.remove(page);
    }
  }

  private static void removeLinks(ArrayNode list, Set<String> selected, boolean ids) {
    for (int i = list.size() - 1; i >= 0; i--) {
      var row = list.get(i);
      if (selected.contains(ids ? row.stringValue() : row.path("project_source_id").stringValue()))
        list.remove(i);
    }
  }

  private Set<String> objects(JsonNode manifest, String prefix) {
    var keys = new HashSet<String>();
    for (var list : manifest.path("list_snapshots")) {
      keys.add(objectKey(list.get("object_ref"), prefix));
      for (var item : list.path("items"))
        for (var detail : item.path("details"))
          keys.add(objectKey(detail.get("object_ref"), prefix));
    }
    return keys;
  }

  private String objectKey(JsonNode ref, String prefix) {
    String key = ref.path("key").asText("");
    if (!bucket.equals(ref.path("bucket").asText(""))
        || !key.startsWith(prefix)
        || key.contains("..")) throw new IllegalStateException("Invalid object reference");
    return key;
  }

  private JsonNode read(String key) {
    return json.readTree(
        clients.getObject().getObjectAsBytes(r -> r.bucket(bucket).key(key)).asByteArray());
  }

  private void writeOnce(String key, JsonNode body) {
    try {
      clients
          .getObject()
          .putObject(
              r -> r.bucket(bucket).key(key).contentType("application/json").ifNoneMatch("*"),
              RequestBody.fromBytes(json.writeValueAsBytes(body)));
    } catch (S3Exception error) {
      if (error.statusCode() != 412 || !body.equals(read(key))) throw error;
    }
  }

  private void delete(String key) {
    clients.getObject().deleteObject(r -> r.bucket(bucket).key(key));
  }

  private void obsolete(Task work, Set<String> keys) {
    db.sql(
            "UPDATE project_artifact_cleanup SET obsolete_keys=CAST(? AS jsonb) WHERE cleanup_job_id=? AND scope_id=? AND kind=?")
        .params(json.writeValueAsString(keys), work.job(), work.scope(), work.kind())
        .update();
  }

  private void complete(Task work) {
    db.sql(
            "UPDATE project_artifact_cleanup SET completed_at=clock_timestamp() WHERE cleanup_job_id=? AND scope_id=? AND kind=?")
        .params(work.job(), work.scope(), work.kind())
        .update();
    deletions.finishArtifactDeletion(work.job());
  }
}
