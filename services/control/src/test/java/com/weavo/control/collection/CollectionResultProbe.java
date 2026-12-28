package com.weavo.control.collection;

import static org.assertj.core.api.Assertions.assertThat;

import com.weavo.control.analysis.application.InitialAnalysisResults.Outcome;
import com.weavo.control.collection.application.CollectionResults;
import com.weavo.control.job.application.JobLedger;
import com.weavo.control.job.application.WorkerLeases;
import com.weavo.testing.Messages;
import com.weavo.worker.infrastructure.messaging.CommandEnvelope;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/** 실제 수집 작업을 점유한 시도에서 받은 결과로만 후속 적재를 검증한다. */
public record CollectionResultProbe(
    JdbcClient db,
    ObjectMapper json,
    TransactionTemplate transactions,
    JobLedger ledger,
    WorkerLeases leases,
    CollectionResults results,
    String bucket) {

  public Object race(
      JsonNode in,
      com.weavo.control.job.infrastructure.OutboxPublisher outbox,
      java.util.function.BiFunction<
              software.amazon.awssdk.services.sqs.SqsClient,
              CollectionResults,
              com.weavo.control.analysis.infrastructure.AnalysisResultListener>
          listener) {
    return transactions.execute(tx -> {
      tx.setRollbackOnly();
      var input = json.createObjectNode();
      input.putArray("canIngest").add(true);
      var command = enqueue(input, null);
      var job = id(command, "job_id");
      var event = completed(command, input);
      var attempt = id(event.path("payload"), "attempt_id");
      assertThat(leases.claim("COLLECTION", job, attempt).status()).isEqualTo("ACQUIRED");
      if (in.has("dlq")) {
        assertThat(outbox.inspectDeadLetter(job, command.toString())).isTrue();
        var active =
            db.sql("SELECT status='RUNNING' AND active_attempt_id=? FROM job WHERE job_id=?")
                .params(attempt, job)
                .query(Boolean.class)
                .single();
        return Map.of("finished", !active, "requeues", attempts(job));
      }
      if (in.has("lateResult") || in.has("arrivals")) {
        db.sql("UPDATE job SET lease_expires_at=clock_timestamp(), status='RUNNING' WHERE job_id=?")
            .param(job)
            .update();
        if (in.has("lateResult")) {
          var late = results.receive(event);
          var sent = new java.util.ArrayList<String>();
          var sender =
              org.mockito.Mockito.mock(
                  com.weavo.control.job.infrastructure.WorkerCommandSender.class);
          org.mockito.Mockito.doAnswer(
                  call -> {
                    sent.add(call.getArgument(1));
                    return null;
                  })
              .when(sender)
              .send(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any());
          var publisher =
              new com.weavo.control.job.infrastructure.OutboxPublisher(
                  db, transactions, sender, null, null, 60);
          assertThat(publisher.publishNext()).isTrue();
          return Map.of(
              "sameJobRequeued",
              sent.size() == 1 && json.readTree(sent.getFirst()).equals(command),
              "lateAccepted",
              late == Outcome.ACCEPTED);
        }
        var next = completed(command, input);
        assertThat(leases.claim("COLLECTION", job, id(next.path("payload"), "attempt_id")).status())
            .isEqualTo("ACQUIRED");
        var received = new java.util.ArrayList<String>();
        if (results.receive(event) == Outcome.ACCEPTED) received.add("A");
        if (results.receive(next) == Outcome.ACCEPTED) received.add("B");
        return Map.of("accepted", received, "outboxCount", childCount(job));
      }
      if (in.has("crashBeforeCommit")) {
        var sqs =
            org.mockito.Mockito.mock(
                software.amazon.awssdk.services.sqs.SqsClient.class,
                org.mockito.Answers.CALLS_REAL_METHODS);
        org.mockito.Mockito.doReturn(
                software.amazon.awssdk.services.sqs.model.GetQueueUrlResponse.builder()
                    .queueUrl("queue")
                    .build())
            .when(sqs)
            .getQueueUrl(
                org.mockito.ArgumentMatchers.any(
                    software.amazon.awssdk.services.sqs.model.GetQueueUrlRequest.class));
        org.mockito.Mockito.doReturn(
                software.amazon.awssdk.services.sqs.model.ReceiveMessageResponse.builder()
                    .messages(
                        software.amazon.awssdk.services.sqs.model.Message.builder()
                            .body(event.toString())
                            .receiptHandle("receipt")
                            .build())
                    .build())
            .when(sqs)
            .receiveMessage(
                org.mockito.ArgumentMatchers.any(
                    software.amazon.awssdk.services.sqs.model.ReceiveMessageRequest.class));
        var acks = new java.util.concurrent.atomic.AtomicInteger();
        org.mockito.Mockito.doAnswer(
                call -> {
                  acks.incrementAndGet();
                  return null;
                })
            .when(sqs)
            .deleteMessage(
                org.mockito.ArgumentMatchers.any(
                    software.amazon.awssdk.services.sqs.model.DeleteMessageRequest.class));
        var broken = org.mockito.Mockito.mock(CollectionResults.class);
        org.mockito.Mockito.when(broken.receive(org.mockito.ArgumentMatchers.any()))
            .thenAnswer(call -> {
              db.sql("SAVEPOINT before_result").update();
              assertThat(results.receive(call.getArgument(0))).isEqualTo(Outcome.ACCEPTED);
              db.sql("ROLLBACK TO SAVEPOINT before_result").update();
              throw new IllegalStateException("commit failed");
            });
        listener.apply(sqs, broken).poll();
        boolean ackBeforeCommit = acks.get() > 0;
        assertThat(childCount(job)).isZero();
        assertThat(receipts(job)).isZero();
        assertThat(
                db.sql("SELECT status FROM job WHERE job_id=?")
                    .param(job)
                    .query(String.class)
                    .single())
            .isEqualTo("RUNNING");
        listener.apply(sqs, results).poll();
        assertThat(acks.get()).isOne();
        return Map.of(
            "receipts",
            receipts(job),
            "outboxCount",
            childCount(job),
            "ackBeforeCommit",
            ackBeforeCommit);
      }
      assertThat(results.receive(event)).isEqualTo(Outcome.ACCEPTED);
      assertThat(results.receive(event)).isEqualTo(Outcome.DUPLICATE);
      return Map.of(
          "receipts", receipts(job), "outboxCount", childCount(job), "requeues", attempts(job));
    });
  }

  private int attempts(UUID job) {
    return db.sql("SELECT attempts FROM outbox WHERE job_id=?")
        .param(job)
        .query(Integer.class)
        .single();
  }

  private int receipts(UUID job) {
    return db.sql("SELECT count(*) FROM received_event WHERE job_id=?")
        .param(job)
        .query(Integer.class)
        .single();
  }

  public Object observe(JsonNode input) {
    return transactions.execute(tx -> {
      tx.setRollbackOnly();
      return exercise(input);
    });
  }

  private Object exercise(JsonNode input) {
    var change = "INITIAL".equals(input.path("reason").asString("")) ? UUID.randomUUID() : null;
    var command = enqueue(input, change);
    var job = id(command, "job_id");
    var event = completed(command, input);
    var payload = event.get("payload");
    var attempt = id(payload, "attempt_id");
    assertThat(leases.claim("COLLECTION", job, attempt).status()).isEqualTo("ACQUIRED");
    var stale = completed(command, input);
    assertThat(results.receive(stale)).isEqualTo(Outcome.STALE);
    var revised = event.deepCopy().put("event_id", UUID.randomUUID().toString());
    ((ObjectNode) revised.path("payload").path("project_results").get(0))
        .put("connector_revision", 9999);
    assertThat(results.receive(revised)).isEqualTo(Outcome.STALE);
    assertThat(childCount(job)).isZero();
    assertThat(results.receive(event)).isEqualTo(Outcome.ACCEPTED);
    assertThat(results.receive(event)).isEqualTo(Outcome.DUPLICATE);
    var replay = event.deepCopy().put("event_id", UUID.randomUUID().toString());
    assertThat(results.receive(replay)).isIn(Outcome.DUPLICATE, Outcome.STALE);

    var receipt =
        db.sql(
                """
                SELECT j.accepted_result_ref::text FROM job j JOIN received_event e USING(job_id)
                WHERE j.job_id=? AND j.accepted_event_id=e.event_id AND e.event_id=? AND e.attempt_id=?
                """)
            .params(job, id(event, "event_id"), attempt)
            .query(String.class)
            .single();
    var ref = json.readTree(receipt);
    assertThat(ref.get("bucket").stringValue()).isEqualTo(bucket);
    assertThat(ref.get("key").stringValue())
        .isEqualTo("collections/" + job + "/attempts/" + attempt + "/result.json");
    var commands =
        db.sql(
                """
                SELECT o.payload::text FROM job j JOIN outbox o USING(job_id)
                WHERE j.parent_job_id=? AND j.job_type='INGESTION' AND o.worker_queue='ingestion'
                """)
            .param(job)
            .query((r, n) -> json.readTree(r.getString(1)))
            .list();
    var outbox = commands.stream().map(c -> c.get("command_type").stringValue()).toList();
    assertThat(childCount(job)).isEqualTo(commands.size());
    var target = command.path("payload").get("projects").get(0);
    var link = id(target, "project_source_id");
    for (var row : payload.get("project_results")) {
      boolean eligible = row.get("can_ingest").booleanValue();
      assertThat(
              db.sql(
                      """
                      SELECT can_ingest=? AND (ingestion_job_id IS NOT NULL)=?
                      FROM job_project_result WHERE job_id=? AND project_source_id=?
                      """)
                  .params(eligible, eligible, job, id(row, "project_source_id"))
                  .query(Boolean.class)
                  .single())
          .isTrue();
    }
    if (input.has("newBeforeStop") && input.get("newBeforeStop").intValue() == 0) {
      boolean issue =
          db.sql("SELECT EXISTS(SELECT 1 FROM source_issue WHERE project_source_id=?)")
              .param(link)
              .query(Boolean.class)
              .single();
      return Map.of("outbox", outbox, "zeroIssue", issue);
    }
    assertThat(commands).hasSize(1);
    var child = commands.getFirst();
    assertThat(child.get("parent_job_id").stringValue()).isEqualTo(job.toString());
    assertThat(
            db.sql(
                    """
                    SELECT r.ingestion_job_id FROM job_project_result r JOIN job_project_result i
                      ON i.job_id=r.ingestion_job_id AND i.project_source_id=r.project_source_id
                    WHERE r.job_id=? AND r.project_source_id=?
                    """)
                .params(job, link)
                .query(UUID.class)
                .single())
        .isEqualTo(id(child, "job_id"));
    var request = child.get("payload");
    assertThat(request.get("source_id")).isEqualTo(payload.get("source_id"));
    assertThat(request.get("change_job_id")).isEqualTo(command.get("parent_job_id"));
    for (var field :
        new String[] {
          "project_id",
          "project_source_id",
          "schema_version",
          "connector_revision",
          "schema",
          "field_connectors"
        }) assertThat(request.get(field)).isEqualTo(target.get(field));
    boolean same = request.get("snapshot_ref").equals(payload.get("snapshot_ref"));
    assertThat(same).isTrue();
    if ("collection-completed-null-skips".equals(input.path("message").asString(""))) {
      return db.sql(
              """
              SELECT null_skipped_record_count,normal_extracted_record_count
              FROM job_project_result WHERE job_id=? AND project_source_id=?
              """)
          .params(job, link)
          .query((r, n) -> Map.of("skipped", r.getLong(1), "normal", r.getInt(2), "outbox", outbox))
          .single();
    }
    var mode = request.get("mode").stringValue();
    if (change != null) return Map.of("outbox", outbox, "mode", mode, "sameSnapshot", same);
    if (input.has("stopReason")) return Map.of("outbox", outbox, "mode", mode);
    return Map.of("outbox", outbox, "sameSnapshot", same);
  }

  /** 적재·집계 시나리오도 실제 수집 명령과 점유 결과로 적재 작업을 만든다. */
  UUID collect(UUID change, int targets) {
    var input = json.createObjectNode();
    var eligible = input.putArray("canIngest");
    for (int i = 0; i < targets; i++) eligible.add(true);
    var command = enqueue(input, change);
    var job = id(command, "job_id");
    var result = completed(command, input);
    var attempt = id(result.get("payload"), "attempt_id");
    assertThat(leases.claim("COLLECTION", job, attempt).status()).isEqualTo("ACQUIRED");
    assertThat(results.receive(result)).isEqualTo(Outcome.ACCEPTED);
    assertThat(childCount(job)).isEqualTo(targets);
    return job;
  }

  private int childCount(UUID job) {
    return db.sql("SELECT count(*) FROM job WHERE parent_job_id=? AND job_type='INGESTION'")
        .param(job)
        .query(Integer.class)
        .single();
  }

  ObjectNode completed(ObjectNode command, JsonNode input) {
    var event = Messages.resultFor(command, input.path("message").asString("collection.completed"));
    var payload = (ObjectNode) event.get("payload");
    var attempt = UUID.randomUUID();
    var job = id(command, "job_id");
    var requested = Instant.parse(command.get("requested_at").stringValue());
    payload
        .put("attempt_id", attempt.toString())
        .put("started_at", requested.plusSeconds(10).toString())
        .put("finished_at", requested.plusSeconds(70).toString());
    ((ObjectNode) payload.get("snapshot_ref"))
        .put("bucket", bucket)
        .put("key", "collections/" + job + "/attempts/" + attempt + "/manifest.json");
    var projects = command.path("payload").get("projects");
    var rows = (ArrayNode) payload.get("project_results");
    var first = (ObjectNode) rows.get(0);
    if (input.has("stopReason")) {
      int count =
          projects.get(0).get("latest_records").size() + input.get("newBeforeStop").intValue();
      payload
          .put("list_item_count", count)
          .put("stop_reason", input.get("stopReason").stringValue());
      first.put("normal_extracted_record_count", count);
      if (!input.get("canIngest").get(0).booleanValue()) {
        first.put("can_ingest", false);
        payload.putNull("snapshot_ref");
      }
    }
    for (int i = 1; i < projects.size(); i++) {
      var row = first.deepCopy();
      row.set("project_source_id", projects.get(i).get("project_source_id"));
      if (!input.get("canIngest").get(i).booleanValue()) {
        payload.put("status", "PARTIAL");
        row.put("status", "FAILED")
            .put("can_ingest", false)
            .put("normal_extracted_record_count", 0);
        row.set(
            "error",
            Messages.example("collection-empty-extraction-null-skips")
                .path("payload")
                .get("error"));
        row.put("null_skipped_record_count", 2);
      }
      rows.add(row);
    }
    return event;
  }

  ObjectNode enqueue(JsonNode input, UUID change) {
    var now = db.sql("SELECT clock_timestamp()").query(Timestamp.class).single().toInstant();
    var job = UUID.randomUUID();
    var command = Messages.example("collection.execute", now).put("job_id", job.toString());
    var payload = (ObjectNode) command.get("payload");
    var source = id(payload, "source_id");
    var navigation = payload.get("navigation");
    var url = navigation.get("list_url").stringValue();
    var projects = (ArrayNode) payload.get("projects");
    var first = (ObjectNode) projects.get(0);
    var project = id(first, "project_id");
    var status = change == null ? "ACTIVE" : "APPLYING";
    db.sql(
            """
            INSERT INTO project(project_id,owner_id,name,collection_purpose,email_enabled,status,current_job_id)
            VALUES(?,?,'test','test',false,?,?)
            """)
        .params(project, UUID.randomUUID(), status, change)
        .update();
    db.sql(
            """
            INSERT INTO shared_source(source_id,list_url,navigation_revision,list_navigation_rules,status)
            VALUES(?,?,?,CAST(? AS jsonb),'ACTIVE')
            """)
        .params(source, url, payload.get("navigation_revision").intValue(), navigation.toString())
        .update();
    UUID analysis = null;
    if (change != null) {
      command.put("parent_job_id", change.toString());
      payload.put("execution_reason", "INITIAL").put("max_duration_seconds", 600);
      first.put("collection_mode", "FULL").putArray("latest_records");
      first.set("schema", Messages.example("schema.prepare").path("payload").get("schema"));
    }
    for (int i = 1; i < input.path("canIngest").size(); i++)
      projects.add(first.deepCopy().put("project_source_id", UUID.randomUUID().toString()));
    if (change != null) analysis = prepared(project, change, projects, navigation);
    ledger.enqueue(
        project,
        source,
        analysis,
        new CommandEnvelope<>(
            1,
            "collection.execute",
            job.toString(),
            change == null ? null : change.toString(),
            command.get("requested_at").stringValue(),
            command.get("expires_at").stringValue(),
            payload));
    for (var target : projects) {
      var link = id(target, "project_source_id");
      db.sql(
              """
              INSERT INTO project_source(project_source_id,project_id,source_id,submitted_list_url,status,connector_revision)
              VALUES (?,?,?,?,?,?)
              """)
          .params(link, project, source, url, status, target.get("connector_revision").intValue())
          .update();
      db.sql("INSERT INTO job_project_result(job_id,project_source_id,status) VALUES(?,?,'QUEUED')")
          .params(job, link)
          .update();
      if (change != null)
        db.sql(
                """
                INSERT INTO job_execution_link(request_job_id,collection_job_id,project_source_id,status)
                VALUES(?,?,?,'QUEUED')
                """)
            .params(change, job, link)
            .update();
    }
    return command;
  }

  private UUID prepared(UUID project, UUID change, ArrayNode targets, JsonNode navigation) {
    var analysis = UUID.randomUUID();
    var candidate = json.createObjectNode();
    candidate.set("schema", targets.get(0).get("schema"));
    var configs = candidate.putArray("source_configs");
    for (var target : targets) {
      var config = configs.addObject();
      config.set("navigation", navigation);
      for (String field :
          new String[] {"project_source_id", "connector_revision", "field_connectors"})
        config.set(field, target.get(field));
    }
    db.sql(
            """
            INSERT INTO analysis(analysis_id,project_id,mode,current_revision,candidate_settings,status)
            VALUES(?,?,'INITIAL',1,CAST(? AS jsonb),'READY')
            """)
        .params(analysis, project, candidate.toString())
        .update();
    db.sql("UPDATE project SET current_analysis_id=? WHERE project_id=?")
        .params(analysis, project)
        .update();
    db.sql(
            """
            INSERT INTO job(job_id,project_id,analysis_id,job_type,status,started_at)
            VALUES(?,?,?,'CHANGE','RUNNING',clock_timestamp())
            """)
        .params(change, project, analysis)
        .update();
    db.sql(
            """
            INSERT INTO approved_change(change_job_id,project_id,analysis_id,candidate_revision,candidate_settings,approved_samples)
            VALUES(?,?,?,1,CAST(? AS jsonb),'[]')
            """)
        .params(change, project, analysis, candidate.toString())
        .update();
    var command = Messages.example("schema.prepare").put("parent_job_id", change.toString());
    ((ObjectNode) command.get("payload")).put("change_job_id", change.toString());
    var done = Messages.resultFor(command, "schema.prepared");
    ((ObjectNode) done.get("payload")).put("change_job_id", change.toString());
    var child = id(command, "job_id");
    db.sql(
            """
            INSERT INTO job(job_id,parent_job_id,project_id,analysis_id,job_type,status,accepted_event_id,ingestion_result,completed_at)
            VALUES(?,?,?,?,'SCHEMA_PREPARE','SUCCEEDED',?,CAST(? AS jsonb),clock_timestamp())
            """)
        .params(
            child, change, project, analysis, id(done, "event_id"), done.get("payload").toString())
        .update();
    db.sql(
            """
            INSERT INTO outbox(event_id,job_id,message_type,worker_queue,payload,published_at)
            VALUES(?,?,'schema.prepare','ingestion',CAST(? AS jsonb),clock_timestamp())
            """)
        .params(UUID.randomUUID(), child, command.toString())
        .update();
    return analysis;
  }

  private static UUID id(JsonNode node, String field) {
    return UUID.fromString(node.get(field).stringValue());
  }

  public void checkRetirement() {
    transactions.executeWithoutResult(tx -> {
      tx.setRollbackOnly();
      var input = json.createObjectNode();
      input.putArray("canIngest").add(true);
      var command = enqueue(input, null);
      var job = id(command, "job_id");
      var source = id(command.get("payload"), "source_id");
      var event = completed(command, input);
      var previous = UUID.randomUUID();
      var prefix = "collections/" + previous + "/attempts/" + UUID.randomUUID() + "/";
      var old = json.createObjectNode().put("bucket", bucket).put("key", prefix + "manifest.json");
      db.sql(
              "INSERT INTO job(job_id,job_type,status,source_id,accepted_result_ref) VALUES(?,'COLLECTION','SUCCEEDED',?,CAST(? AS jsonb))")
          .params(previous, source, old.toString())
          .update();
      db.sql(
              "INSERT INTO job(job_id,job_type,status,parent_job_id) VALUES(?,'INGESTION','RUNNING',?)")
          .params(UUID.randomUUID(), previous)
          .update();
      db.sql("UPDATE shared_source SET latest_snapshot_ref=CAST(? AS jsonb) WHERE source_id=?")
          .params(old.toString(), source)
          .update();
      assertThat(leases.claim("COLLECTION", job, id(event.get("payload"), "attempt_id")).status())
          .isEqualTo("ACQUIRED");
      assertThat(results.receive(event)).isEqualTo(Outcome.ACCEPTED);
      assertThat(
              db.sql("SELECT latest_snapshot_ref->>'key' FROM shared_source WHERE source_id=?")
                  .param(source)
                  .query(String.class)
                  .single())
          .isEqualTo(event.at("/payload/snapshot_ref/key").asString());
      assertThat(
              db.sql(
                      "UPDATE project_artifact_cleanup SET queued_at=clock_timestamp()-interval '30 days' WHERE scope_id=? AND kind='RETIRE'")
                  .param(previous)
                  .update())
          .isOne();
      var client = org.mockito.Mockito.mock(software.amazon.awssdk.services.s3.S3Client.class);
      var beans =
          new org.springframework.beans.factory.support.StaticListableBeanFactory(
              Map.of("s3", client));
      var cleanup =
          new com.weavo.control.project.infrastructure.ArtifactCleanup(
              db,
              transactions,
              json,
              beans.getBeanProvider(software.amazon.awssdk.services.s3.S3Client.class),
              bucket,
              60,
              null);
      var keys =
          java.util.Set.of(
              prefix + "manifest.json",
              prefix + "list/0.html",
              "collections/" + job + "/attempts/" + UUID.randomUUID() + "/result.json");
      com.weavo.control.project.ArtifactCleanupProbe.listObjects(client, keys);
      assertThat(cleanup.cleanOne()).isFalse();
      db.sql("UPDATE job SET status='SUCCEEDED' WHERE parent_job_id=?").param(previous).update();
      assertThat(cleanup.cleanOne()).isTrue();
      assertThat(
              db.sql(
                      "SELECT completed_at IS NOT NULL FROM project_artifact_cleanup WHERE scope_id=?")
                  .param(previous)
                  .query(Boolean.class)
                  .single())
          .isTrue();
      org.mockito.Mockito.verify(client, org.mockito.Mockito.times(2))
          .deleteObject(
              org.mockito.ArgumentMatchers
                  .<java.util.function.Consumer<
                          software.amazon.awssdk.services.s3.model.DeleteObjectRequest.Builder>>
                      any());
      assertThat(
              db.sql("SELECT accepted_result_ref IS NULL FROM job WHERE job_id=?")
                  .param(previous)
                  .query(Boolean.class)
                  .single())
          .isTrue();
    });
  }

  public void checkFieldFailure(
      com.weavo.control.collection.application.FieldFailureEvidence failures,
      com.weavo.control.collection.application.AppendResults appends) {
    transactions.executeWithoutResult(tx -> {
      tx.setRollbackOnly();
      var parent = collect(null, 1);
      var command =
          json.readTree(
              db.sql(
                      "SELECT o.payload::text FROM outbox o JOIN job j USING(job_id) WHERE j.parent_job_id=? AND j.job_type='INGESTION'")
                  .param(parent)
                  .query(String.class)
                  .single());
      var request = command.get("payload");
      var job = id(command, "job_id");
      var link = id(request, "project_source_id");
      var field = request.at("/schema/fields/0/field_id").asString();
      var attempt = UUID.randomUUID();
      var key = "failures/INGESTION/" + job + "/" + attempt + "/" + link + "/" + field + "/0.json";
      var observed =
          java.time.Instant.now().truncatedTo(java.time.temporal.ChronoUnit.MILLIS).plusNanos(789);
      var event = Messages.resultFor((ObjectNode) command, "ingestion-failed");
      var data = (ObjectNode) event.get("payload");
      for (var k :
          List.of(
              "project_id",
              "project_source_id",
              "source_id",
              "mode",
              "schema_version",
              "connector_revision",
              "change_job_id")) data.set(k, request.get(k));
      var error = (ObjectNode) data.get("error");
      error.put("code", "PARSER_FAILED");
      var item =
          error
              .putArray("failure_evidence")
              .addObject()
              .put("project_source_id", link.toString())
              .put("field_id", field)
              .put("expires_at", observed.plus(java.time.Duration.ofDays(7)).toString());
      item.putObject("ref").put("key", key).put("bucket", bucket);
      var wrong = error.deepCopy();
      ((ObjectNode) wrong.at("/failure_evidence/0/ref"))
          .put("key", key.replace(job.toString(), UUID.randomUUID().toString()));
      org.assertj.core.api.Assertions.assertThatThrownBy(() -> failures.register(job, link, wrong))
          .isInstanceOf(IllegalArgumentException.class);
      assertThat(appends.receive(event)).isEqualTo(Outcome.ACCEPTED);
      assertThat(appends.receive(event)).isEqualTo(Outcome.DUPLICATE);
      var obj =
          json.createObjectNode()
              .put("format_version", 1)
              .put("reporting_service", "INGESTION")
              .put("project_id", request.get("project_id").asString())
              .put("job_id", job.toString())
              .put("attempt_id", attempt.toString())
              .put("project_source_id", link.toString())
              .put("field_id", field)
              .put("failure_index", 0)
              .put("observed_at", observed.toString());
      obj.putArray("raw_values").add("bad value");
      var client = org.mockito.Mockito.mock(software.amazon.awssdk.services.s3.S3Client.class);
      var beans =
          new org.springframework.beans.factory.support.StaticListableBeanFactory(
              Map.of("s3", client));
      var storage =
          new com.weavo.control.collection.application.FieldFailureEvidence(
              db,
              json,
              beans.getBeanProvider(software.amazon.awssdk.services.s3.S3Client.class),
              bucket);
      org.mockito.Mockito.when(
              client.getObjectAsBytes(
                  org.mockito.ArgumentMatchers
                      .<java.util.function.Consumer<
                              software.amazon.awssdk.services.s3.model.GetObjectRequest.Builder>>
                          any()))
          .thenReturn(
              software.amazon.awssdk.core.ResponseBytes.fromByteArray(
                  software.amazon.awssdk.services.s3.model.GetObjectResponse.builder().build(),
                  json.writeValueAsBytes(obj)));
      assertThat(storage.loadNext()).isTrue();
      assertThat(storage.loadNext()).isFalse();
      assertThat(
              db.sql("SELECT raw_values->>0 FROM field_failure_evidence WHERE object_key=?")
                  .param(key)
                  .query(String.class)
                  .single())
          .isEqualTo("bad value");
      db.sql(
              "UPDATE field_failure_evidence SET expires_at=clock_timestamp()-interval '1 second', next_attempt_at=clock_timestamp() WHERE object_key=?")
          .param(key)
          .update();
      storage.expire();
      assertThat(
              db.sql("SELECT count(*) FROM field_failure_evidence WHERE object_key=?")
                  .param(key)
                  .query(Integer.class)
                  .single())
          .isZero();
      org.mockito.Mockito.verify(client)
          .deleteObject(
              org.mockito.ArgumentMatchers
                  .<java.util.function.Consumer<
                          software.amazon.awssdk.services.s3.model.DeleteObjectRequest.Builder>>
                      any());
    });
  }
}
