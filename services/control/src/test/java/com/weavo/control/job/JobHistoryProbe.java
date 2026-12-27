package com.weavo.control.job;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** 공유 수집의 실제 작업과 요청자별 연결을 구분해 HTTP 응답을 검증한다. */
public record JobHistoryProbe(
    JdbcClient db, MockMvc mvc, ObjectMapper json, TransactionTemplate transactions, UUID owner) {
  private static final String JOBS = "/control/v1/jobs/";
  private static final String NORMAL = "normal_extracted_record_count";

  public Object observe(JsonNode input) {
    return transactions.execute(tx -> {
      tx.setRollbackOnly();
      try {
        var source = UUID.randomUUID();
        db.sql(
                """
                INSERT INTO shared_source(source_id,list_url,navigation_revision,list_navigation_rules,status)
                VALUES(?,'https://school.example/notices',1,'{}','ACTIVE')
                """)
            .param(source)
            .update();
        var project = project(owner);
        var link = link(project, source);
        return input.has("runs")
            ? recent(input, source, project, link)
            : manual(input, source, project, link);
      } catch (Exception e) {
        throw new AssertionError("작업 조회 검증 실패", e);
      }
    });
  }

  private Object recent(JsonNode input, UUID source, UUID project, UUID link) throws Exception {
    var list = list(project);
    var filtered = list + "?project_source_id=" + link;
    assertThat(read(list, 200).get("jobs").isEmpty()).isTrue();
    assertThat(read(filtered, 200).get("jobs").isEmpty()).isTrue();
    read(list + "?project_source_id=" + UUID.randomUUID(), 404);
    var otherOwner = project(UUID.randomUUID());
    var otherLink = link(otherOwner, source);
    read(list + "?project_source_id=" + otherLink, 404);
    read(list(otherOwner), 404);

    // now()는 트랜잭션 안에서 동일하다. 가장 큰 UUID만 앞선 날짜로 보내 두 정렬 기준을 모두 검사한다.
    var runs = new ArrayList<UUID>();
    for (int i = 0; i < input.get("runs").intValue(); i++) runs.add(UUID.randomUUID());
    runs.sort(Comparator.comparing(UUID::toString).reversed());
    var newest = runs.get(1);
    for (var run : runs) {
      job(run, "COLLECTION", "SUCCEEDED", project, source, null);
      result(run, link, "SUCCEEDED", 40);
    }
    db.sql("UPDATE job SET created_at=created_at-interval '1 day' WHERE job_id=?")
        .param(runs.getFirst())
        .update();
    for (int i = 0; i < input.get("sameRunRequests").intValue(); i++)
      manualRequest(project, newest, link);
    if (input.get("unmeasured").booleanValue())
      append(newest, project, source, link, "QUEUED", null);
    append(runs.get(2), project, source, link, "SUCCEEDED", 7);
    var measuredZero = runs.get(3);
    db.sql("UPDATE job_project_result SET normal_extracted_record_count=0 WHERE job_id=?")
        .param(measuredZero)
        .update();

    assertThat(read(list, 200).get("jobs").size()).isEqualTo(5);
    var jobs = read(filtered, 200).get("jobs");
    var ids = new HashSet<String>();
    for (int i = 0; i < jobs.size(); i++) {
      var item = jobs.get(i);
      var id = item.get("job_id").stringValue();
      ids.add(id);
      assertThat(id).isEqualTo(runs.get(i + 1).toString());
      assertThat(item.get("job_type").stringValue()).isEqualTo("COLLECTION");
      assertThat(item.get("status").stringValue()).isEqualTo("SUCCEEDED");
      Instant.parse(item.get("created_at").stringValue());
      only(item, link);
    }
    var current = only(jobs.get(0), link);
    assertThat(current.get("status").stringValue()).isEqualTo("RUNNING");
    assertThat(current.get(NORMAL).isNull()).isTrue();
    assertThat(only(jobs.get(1), link).get(NORMAL).intValue()).isEqualTo(7);
    assertThat(only(jobs.get(2), link).get(NORMAL).isIntegralNumber()).isTrue();
    assertThat(only(jobs.get(2), link).get(NORMAL).intValue()).isZero();
    assertThat(only(read(detail(newest, project), 200), link)).isEqualTo(current);
    read(JOBS + newest, 400);
    read(detail(newest, project(owner)), 404);
    read(detail(UUID.randomUUID(), project), 404);
    for (var state : new String[] {"DELETING", "DELETE_FAILED"}) {
      var hidden = project(owner);
      var hiddenJob = UUID.randomUUID();
      job(hiddenJob, "COLLECTION", "SUCCEEDED", hidden, source, null);
      result(hiddenJob, link(hidden, source), "SUCCEEDED", 3);
      db.sql("UPDATE project SET status=? WHERE project_id=?").params(state, hidden).update();
      read(list(hidden), 404);
      read(detail(hiddenJob, hidden), 404);
    }
    var observed =
        json.createObjectNode()
            .put("shown", jobs.size())
            .put("duplicated", ids.size() != jobs.size());
    observed.set("unmeasuredCount", current.get(NORMAL));
    return observed;
  }

  private Object manual(JsonNode input, UUID source, UUID project, UUID link) throws Exception {
    var other = project(owner);
    var otherLink = link(other, source);
    var foreign = project(UUID.randomUUID());
    var foreignLink = link(foreign, source);
    var collection = UUID.randomUUID();
    job(collection, "COLLECTION", "SUCCEEDED", null, source, null);
    result(collection, link, "SUCCEEDED", 40);
    result(collection, otherLink, "SUCCEEDED", 13);
    result(collection, foreignLink, "SUCCEEDED", 23);
    var request = manualRequest(project, collection, link);
    append(collection, project, source, link, "FAILED", null);
    append(collection, other, source, otherLink, "SUCCEEDED", 9);
    var shared = read(detail(collection, project), 200);
    assertThat(shared.get("status").stringValue()).isEqualTo("SUCCEEDED");
    var failed = only(shared, link);
    assertThat(failed.get("status").stringValue()).isEqualTo("FAILED");
    assertThat(failed.get("error").get("code").stringValue()).isEqualTo("ACCESS_BLOCKED");
    var success = only(read(detail(collection, other), 200), otherLink);
    assertThat(success.get("status").stringValue()).isEqualTo("SUCCEEDED");
    assertThat(success.get(NORMAL).intValue()).isEqualTo(9);
    read(detail(collection, foreign), 404);
    read(detail(request, other), 404);
    // 같은 소유 프로젝트가 공유 수집에 추가로 참여해도 요청한 연결만 보여야 한다.
    result(collection, link(project, source), "SUCCEEDED", 17);
    var manual = read(detail(request, project), 200);
    assertThat(manual.get("job_type").stringValue()).isEqualTo("MANUAL");
    var shown = only(manual, link);
    assertThat(shown.get("status")).isEqualTo(failed.get("status"));
    assertThat(shown.get("error")).isEqualTo(failed.get("error"));
    var labels =
        Map.of(
            link.toString(),
            input.get("requested").stringValue(),
            otherLink.toString(),
            input.get("success").get(0).stringValue());
    var observed =
        json.createObjectNode()
            .put("completeSuccess", "SUCCEEDED".equals(shown.get("status").stringValue()));
    var visible = observed.putArray("shown");
    for (var row : manual.get("sources"))
      visible.add(labels.get(row.get("project_source_id").stringValue()));
    return observed;
  }

  private JsonNode only(JsonNode job, UUID link) {
    var sources = job.get("sources");
    assertThat(sources.size()).isEqualTo(1);
    var row = sources.get(0);
    assertThat(row.get("project_source_id").stringValue()).isEqualTo(link.toString());
    for (var key :
        new String[] {
          "error", "last_success_at", "next_scheduled_at", "duration_ms", "list_item_count", NORMAL
        }) assertThat(row.has(key)).as(key).isTrue();
    return row;
  }

  private UUID project(UUID user) {
    var project = UUID.randomUUID();
    db.sql(
            """
            INSERT INTO project(project_id,owner_id,name,collection_purpose,email_enabled,status)
            VALUES(?,?,'test','notices',false,'ACTIVE')
            """)
        .params(project, user)
        .update();
    return project;
  }

  private UUID link(UUID project, UUID source) {
    var link = UUID.randomUUID();
    db.sql(
            """
            INSERT INTO project_source(project_source_id,project_id,source_id,submitted_list_url,status,connector_revision)
            VALUES(?,?,?,'https://school.example/notices','ACTIVE',1)
            """)
        .params(link, project, source)
        .update();
    return link;
  }

  private void job(UUID id, String type, String state, UUID project, UUID source, UUID parent) {
    db.sql(
            "INSERT INTO job(job_id,job_type,status,project_id,source_id,parent_job_id) VALUES(?,?,?,?,?,?)")
        .params(id, type, state, project, source, parent)
        .update();
  }

  private void result(UUID job, UUID link, String state, Integer normal) {
    db.sql(
            """
            INSERT INTO job_project_result(job_id,project_source_id,status,normal_extracted_record_count)
            VALUES(?,?,?,?)
            """)
        .params(job, link, state, normal)
        .update();
  }

  private UUID manualRequest(UUID project, UUID collection, UUID link) {
    var request = UUID.randomUUID();
    job(request, "MANUAL", "RUNNING", project, null, null);
    db.sql(
            """
            INSERT INTO job_execution_link(request_job_id,collection_job_id,project_source_id,status)
            VALUES(?,?,?,'RUNNING')
            """)
        .params(request, collection, link)
        .update();
    return request;
  }

  private void append(
      UUID collection, UUID project, UUID source, UUID link, String state, Integer normal) {
    var child = UUID.randomUUID();
    job(child, "INGESTION", state, project, source, collection);
    result(child, link, state, normal);
    db.sql(
            """
            UPDATE job_project_result SET can_ingest=true,ingestion_job_id=?
            WHERE job_id=? AND project_source_id=?
            """)
        .params(child, collection, link)
        .update();
    if ("FAILED".equals(state))
      db.sql(
              """
              UPDATE job_project_result SET error='{"code":"ACCESS_BLOCKED","message":"권한 확인","details":{}}'
              WHERE job_id=?
              """)
          .param(child)
          .update();
  }

  private JsonNode read(String url, int expected) throws Exception {
    var response =
        mvc.perform(get(url).header("Authorization", "Bearer job-history"))
            .andExpect(status().is(expected))
            .andReturn()
            .getResponse();
    return expected == 200 ? json.readTree(response.getContentAsByteArray()) : json.nullNode();
  }

  private static String list(UUID project) {
    return "/control/v1/projects/" + project + "/jobs";
  }

  private static String detail(UUID job, UUID project) {
    return JOBS + job + "?project_id=" + project;
  }
}
