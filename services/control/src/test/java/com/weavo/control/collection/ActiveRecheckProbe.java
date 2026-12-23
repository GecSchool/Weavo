package com.weavo.control.collection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doReturn;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.weavo.control.analysis.application.InitialAnalysisResults.Outcome;
import com.weavo.control.collection.application.ManualDispatch;
import com.weavo.control.collection.domain.LatestRecordCoverage.Target;
import com.weavo.control.collection.infrastructure.CollectionInputs;
import com.weavo.control.project.infrastructure.ProjectSourceQuery;
import com.weavo.testing.Messages;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/** 공개된 연결의 재확인은 새 변경 없이 검증 이후의 수동 수집과 적재가 끝날 때까지 유지한다. */
public record ActiveRecheckProbe(RecheckResultProbe prior, ManualDispatch dispatch) {
  public void verify(UUID owner) {
    for (boolean zeroAgain : List.of(false, true)) {
      clearInvocations(prior.inputs());
      prior
          .fixture()
          .transactions()
          .executeWithoutResult(tx -> {
            tx.setRollbackOnly();
            exercise(owner, zeroAgain);
          });
    }
  }

  private void exercise(UUID owner, boolean zeroAgain) {
    var fixture = prior.fixture();
    var db = fixture.db();
    var api = new RecheckProbe(fixture, prior.mvc(), prior.ends());
    var change = UUID.randomUUID();
    var input = fixture.json().createObjectNode();
    var first = fixture.enqueue(input, change);
    var source = id(first.get("payload"), "source_id");
    var target = first.path("payload").get("projects").get(0);
    var project = id(target, "project_id");
    var link = id(target, "project_source_id");
    db.sql("UPDATE project SET owner_id=? WHERE project_id=?").params(owner, project).update();
    var initial = prior.collect(first, input, false);
    prior.close(api.endResult(change, project, "COMPLETED"), initial);
    var latest =
        Messages.example("collection.execute")
            .path("payload")
            .get("projects")
            .get(0)
            .get("latest_records");
    var connector = target.get("field_connectors").get(0);
    db.sql(
            """
            INSERT INTO field_connector(project_source_id,schema_version,field_id,connector_revision,location,selector,
              extract_type,parser_code) VALUES(?,1,?,?,?,?,?,?)
            """)
        .params(
            link,
            id(connector, "field_id"),
            target.get("connector_revision").intValue(),
            connector.get("location").stringValue(),
            connector.get("selector").stringValue(),
            connector.get("extract").get("type").stringValue(),
            connector.get("parser").get("code").stringValue())
        .update();
    var published = new CollectionInputs.Input(1, target.get("schema"), latest);
    doReturn(Map.of(link, published))
        .when(prior.inputs())
        .load(source, List.of(new Target(project, link)));

    var failed = startManual(project, link, source);
    finishCollection(failed, true);
    var issue =
        db.sql(
                """
                SELECT issue_id FROM source_issue WHERE project_source_id=? AND code='EMPTY_EXTRACTION'
                  AND resolved_at IS NULL AND recheck_allowed AND evidence->>'collection_job_id'=?
                """)
            .params(link, failed.get("job_id").stringValue())
            .query(UUID.class)
            .single();
    // 검증 전에 시작한 실행은 재확인용 수집으로 사용할 수 없다.
    var older = zeroAgain ? null : startManual(project, link, source);
    var request = api.request(project, link);
    var analysis = prior.analysisCommand(request.jobId(), request.analysisId());
    prior.analyze(analysis, project, link, true);
    assertThat(api.request(project, link)).isEqualTo(request);
    var sources = new ProjectSourceQuery(db);
    assertThat(sources.forProject(project).getFirst().currentRecheck()).isEqualTo(request);
    var manual =
        db.sql(
                """
                SELECT j.job_id FROM job j JOIN job_project_result r USING(job_id)
                WHERE j.parent_job_id=? AND j.project_id=? AND j.job_type='MANUAL' AND j.status='RUNNING'
                  AND r.project_source_id=? AND r.status='QUEUED'
                """)
            .params(request.jobId(), project, link)
            .query(UUID.class)
            .single();
    if (older != null) {
      assertThat(dispatch.dispatch(source)).isFalse();
      assertThat(
              db.sql("SELECT count(*) FROM job_execution_link WHERE request_job_id=?")
                  .param(manual)
                  .query(Integer.class)
                  .single())
          .isZero();
      finishCollection(older, true);
    }

    assertThat(dispatch.dispatch(source)).isTrue();
    assertThat(dispatch.dispatch(source)).isFalse();
    var next = linked(manual);
    var item = next.path("payload").get("projects").get(0);
    assertThat(id(item, "project_source_id")).isEqualTo(link);
    assertThat(item.get("collection_mode").stringValue()).isEqualTo("INCREMENTAL");
    assertThat(item.get("field_connectors")).isEqualTo(target.get("field_connectors"));
    assertThat(item.get("latest_records")).isEqualTo(latest);
    finishCollection(next, zeroAgain);
    var collection = id(next, "job_id");
    if (zeroAgain) {
      assertThat(
              db.sql("SELECT count(*) FROM job WHERE parent_job_id=? AND job_type='INGESTION'")
                  .param(collection)
                  .query(Integer.class)
                  .single())
          .isZero();
    } else {
      assertThat(api.request(project, link)).isEqualTo(request);
      assertThat(sources.forProject(project).getFirst().currentRecheck()).isEqualTo(request);
      assertThat(resolved(issue)).isFalse();
      // 별개의 기술 문제는 적재 성공만으로 해제하지 않는다.
      var other = UUID.randomUUID();
      db.sql(
              """
              INSERT INTO source_issue(issue_id,project_id,project_source_id,code,recheck_allowed,occurred_at)
              VALUES(?,?,?,'TECHNICAL_FAILURE',false,clock_timestamp())
              """)
          .params(other, project, link)
          .update();
      var appended = prior.append(collection, 19).get("payload");
      assertThat(appended.get("mode").stringValue()).isEqualTo("APPEND");
      assertThat(appended.get("change_job_id").isNull()).isTrue();
      assertThat(resolved(other)).isFalse();
    }
    assertThat(resolved(issue)).isEqualTo(!zeroAgain);
    assertThat(sources.forProject(project).getFirst().currentRecheck()).isNull();
    assertThat(
            db.sql(
                    "SELECT status FROM job WHERE parent_job_id=? AND job_type='MANUAL' AND completed_at IS NOT NULL")
                .param(request.jobId())
                .query(String.class)
                .single())
        .isEqualTo(zeroAgain ? "FAILED" : "SUCCEEDED");
    assertThat(
            db.sql(
                    """
                    SELECT a.change_job_id FROM approved_change a JOIN project p USING(project_id)
                    JOIN project_source s USING(project_id)
                    WHERE p.project_id=? AND s.project_source_id=? AND p.status='ACTIVE' AND s.status='ACTIVE'
                      AND p.current_job_id IS NULL
                    """)
                .params(project, link)
                .query(UUID.class)
                .single())
        .isEqualTo(change);
  }

  private ObjectNode startManual(UUID project, UUID link, UUID source) {
    try {
      var response =
          prior
              .mvc()
              .perform(
                  post("/control/v1/projects/{p}/sources/{s}/collect", project, link)
                      .header("Authorization", "Bearer recheck-flow"))
              .andExpect(status().isAccepted())
              .andReturn()
              .getResponse();
      var manual = id(prior.fixture().json().readTree(response.getContentAsByteArray()), "job_id");
      assertThat(dispatch.dispatch(source)).isTrue();
      return linked(manual);
    } catch (Exception failure) {
      throw new AssertionError(failure);
    }
  }

  private ObjectNode linked(UUID manual) {
    var fixture = prior.fixture();
    return fixture
        .db()
        .sql(
            """
            SELECT o.payload::text FROM outbox o JOIN job_execution_link l ON l.collection_job_id=o.job_id
            WHERE l.request_job_id=? AND o.message_type='collection.execute' AND o.worker_queue='priority'
              AND o.payload->'payload'->>'execution_reason'='MANUAL'
            """)
        .param(manual)
        .query((r, n) -> (ObjectNode) fixture.json().readTree(r.getString(1)))
        .single();
  }

  private void finishCollection(ObjectNode command, boolean zero) {
    var fixture = prior.fixture();
    var event = fixture.completed(command, fixture.json().createObjectNode());
    var payload = (ObjectNode) event.get("payload");
    assertThat(
            fixture
                .leases()
                .claim("COLLECTION", id(command, "job_id"), id(payload, "attempt_id"))
                .status())
        .isEqualTo("ACQUIRED");
    if (zero) {
      var error =
          Messages.example("collection-empty-extraction-null-skips").path("payload").get("error");
      payload
          .put("status", "FAILED")
          .put("stop_reason", "END_OF_LIST")
          .put("list_item_count", 2)
          .putNull("snapshot_ref");
      payload.set("error", error);
      var row = (ObjectNode) payload.get("project_results").get(0);
      row.put("status", "FAILED")
          .put("can_ingest", false)
          .put("normal_extracted_record_count", 0)
          .put("null_skipped_record_count", 2);
      row.set("error", error);
    }
    assertThat(fixture.results().receive(event)).isEqualTo(Outcome.ACCEPTED);
  }

  private boolean resolved(UUID issue) {
    return prior
        .fixture()
        .db()
        .sql("SELECT resolved_at IS NOT NULL FROM source_issue WHERE issue_id=?")
        .param(issue)
        .query(Boolean.class)
        .single();
  }

  private static UUID id(JsonNode node, String field) {
    return UUID.fromString(node.get(field).stringValue());
  }
}
