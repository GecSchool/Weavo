package com.weavo.ingestion.collection;

import static com.weavo.ingestion.dataset.ChangeFixture.payload;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.weavo.ingestion.collection.IngestFixture.Services;
import com.weavo.ingestion.collection.infrastructure.RecordWriter;
import com.weavo.ingestion.dataset.DatasetService;
import com.weavo.ingestion.job.ReceiptService;
import com.weavo.ingestion.schema.SchemaService;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

@SpringBootTest
class DatasetApplyTest {
  private static final String BODY = "f1109132-a764-4415-a221-e0757bf0b112";
  @Autowired JdbcClient db;
  @Autowired DatasetService datasets;
  @Autowired SchemaService schemas;
  @Autowired ReceiptService receipts;
  @Autowired RecordWriter writer;
  @Autowired TransactionTemplate transactions;
  private IngestFixture fixture;
  private UUID change;

  @BeforeEach
  void open() {
    fixture = new IngestFixture(new Services(db, datasets, schemas, receipts, writer));
    change = fixture.changes.change;
  }

  @AfterEach
  void clean() {
    fixture.close();
  }

  @Test
  void replacementPublishesOnlyTheListedRowsAndRemovesTheOldVersion() {
    fixture.published();
    fixture.handle(fixture.recurring("이전 글"));
    DatasetCommands.openRevision(fixture, change);
    fixture.handle(DatasetCommands.prepareRows(fixture, change, "버려질 준비"));
    var rows = DatasetCommands.prepareRows(fixture, change, "새 글 1", "새 글 2");
    fixture.handle(rows);
    var late = fixture.recurring("늦은 이전 버전 글");

    var result = fixture.handle(DatasetCommands.replace(fixture, change, rows.get("job_id")));
    assertThat(status(result)).isEqualTo("SUCCEEDED");
    assertThat(result.get("schema_version").intValue()).isEqualTo(2);
    assertThat(result.get("dataset_revision").intValue()).isEqualTo(22);
    assertThat(result.get("active_project_source_ids").get(0).stringValue())
        .isEqualTo(fixture.source.toString());
    assertThat(fixture.titles()).containsExactly("새 글 1", "새 글 2");
    assertThat(versions()).containsExactly(2);

    assertThat(error(fixture.handle(late))).isEqualTo("REVISION_CONFLICT");
    var again = fixture.handle(DatasetCommands.replace(fixture, change, rows.get("job_id")));
    assertThat(error(again)).isEqualTo("ALREADY_APPLIED");
    var end = fixture.changes.command("dataset-end-change");
    payload(end).put("disposition", "COMPLETED");
    assertThat(fixture.handle(end).get("replace_committed").booleanValue()).isTrue();

    var next = fixture.recurring("새 글 1", "다음 글");
    payload(next).put("schema_version", 2);
    assertThat(fixture.handle(next).get("inserted_record_count").intValue()).isOne();
  }

  @Test
  void replacementWaitsForEverySource() {
    fixture.published();
    var missing = UUID.randomUUID();
    var begin = IngestProbe.revision(fixture);
    payload(begin).withArray("target_project_source_ids").add(missing.toString());
    payload(begin)
        .withArray("target_connector_revisions")
        .addObject()
        .put("project_source_id", missing.toString())
        .put("schema_version", 2)
        .put("connector_revision", 2);
    fixture.handle(begin);
    var prepare = fixture.changes.command("schema.prepare");
    payload(prepare).put("schema_version", 2);
    fixture.handle(prepare);
    var rows = DatasetCommands.prepareRows(fixture, change, "준비된 글");
    fixture.handle(rows);

    var result = fixture.handle(DatasetCommands.replace(fixture, change, rows.get("job_id")));
    assertThat(error(result)).isEqualTo("REVISION_CONFLICT");
    assertThat(result.get("schema_version").intValue()).isOne();
    assertThat(versions()).containsExactly(1, 2);
  }

  @Test
  void aRepairedConnectorNeedsANewPreparation() {
    fixture.published();
    DatasetCommands.openRevision(fixture, change);
    var old = DatasetCommands.prepareRows(fixture, change, "이전 규칙");
    fixture.handle(old);
    var repaired = fixture.handle(DatasetCommands.connector(fixture, change, 2));
    assertThat(repaired.get("connector_revision").intValue()).isEqualTo(3);

    var stale = DatasetCommands.replace(fixture, change, old.get("job_id"));
    assertThat(error(fixture.handle(stale))).isEqualTo("STALE_CONNECTOR_REVISION");
    assertThat(error(fixture.handle(DatasetCommands.prepareRows(fixture, change, "늦은 글"))))
        .isEqualTo("STALE_CONNECTOR_REVISION");

    var rows = DatasetCommands.prepareRows(fixture, change, "새 규칙");
    payload(rows).put("connector_revision", 3);
    fixture.handle(rows);
    var replace = DatasetCommands.replace(fixture, change, rows.get("job_id"));
    ((ObjectNode) payload(replace).get("connector_revisions").get(0)).put("connector_revision", 3);
    assertThat(status(fixture.handle(replace))).isEqualTo("SUCCEEDED");
    assertThat(fixture.titles()).containsExactly("새 규칙");
  }

  @Test
  void deletionWaitsForApprovedAdditionsAndBlocksLateRows() {
    fixture.changes.publish(1);
    fixture.defineTitle(1);
    var begin = fixture.changes.command("dataset-begin-change");
    var removed =
        UUID.fromString(payload(begin).get("delete_project_source_ids").get(0).stringValue());
    fixture.activate(removed, 1);
    fixture.changes.record(removed);
    fixture.handle(begin);
    assertThat(error(fixture.handle(remove(List.of(fixture.source), removed))))
        .isEqualTo("SOURCE_NOT_READY");
    assertThat(fixture.changes.records()).isOne();

    fixture.handle(fixture.execute("APPROVED_SOURCE_APPEND", change, "추가된 글"));
    var applied = remove(List.of(fixture.source), removed);
    var result = fixture.handle(applied);
    assertThat(result.get("deleted_record_count").intValue()).isOne();
    assertThat(result.get("dataset_revision").intValue()).isEqualTo(22);
    assertThat(fixture.titles()).containsExactly("추가된 글");

    var late = fixture.recurring("지운 출처의 늦은 글");
    payload(late).put("project_source_id", removed.toString());
    assertThat(error(fixture.handle(late))).isEqualTo("SOURCE_DELETED");
    var end = fixture.handle(fixture.changes.command("dataset-end-change"));
    assertThat(end.get("committed_deletions").get(0).get("job_id"))
        .isEqualTo(applied.get("job_id"));
  }

  @Test
  void aRemainingListThatDropsAPublicSourceIsRejected() {
    fixture.published();
    var removed = UUID.randomUUID();
    fixture.activate(removed, 1);
    fixture.handle(DatasetCommands.beginDeletion(fixture, true, removed));
    assertThat(error(fixture.handle(remove(List.of(), removed)))).isEqualTo("REVISION_CONFLICT");
    assertThat(error(fixture.handle(remove(List.of(), fixture.source))))
        .isEqualTo("REVISION_CONFLICT");
    var malformed = remove(List.of(fixture.source), removed);
    payload(malformed).withArray("prepared_results").addObject();
    assertThatThrownBy(() -> fixture.handle(malformed))
        .isInstanceOf(IllegalArgumentException.class);
    assertThat(status(fixture.handle(remove(List.of(fixture.source), removed))))
        .isEqualTo("SUCCEEDED");
  }

  @Test
  void activeConnectorChangesOnlyFromTheExpectedRevision() {
    fixture.published();
    assertThat(status(fixture.handle(DatasetCommands.connector(fixture, null, 1))))
        .isEqualTo("SUCCEEDED");
    assertThat(error(fixture.handle(fixture.recurring("이전 규칙 글"))))
        .isEqualTo("STALE_CONNECTOR_REVISION");
    var stale = fixture.handle(DatasetCommands.connector(fixture, null, 1));
    assertThat(error(stale)).isEqualTo("REVISION_CONFLICT");
    assertThat(stale.get("connector_revision").intValue()).isEqualTo(3);
  }

  @Test
  void aPendingChangeToAPublishedSourceNamesItsIngestion() {
    fixture.changes.publish(1);
    fixture.defineTitle(1);
    fixture.handle(fixture.changes.command("dataset-begin-change"));
    var append = fixture.execute("APPROVED_SOURCE_APPEND", change, "공개된 글");
    fixture.handle(append);

    var result = fixture.handle(DatasetCommands.connector(fixture, change, 1));
    assertThat(error(result)).isEqualTo("SOURCE_ALREADY_PUBLISHED");
    var details = result.get("error").get("details");
    assertThat(details.get("ingestion_job_id")).isEqualTo(append.get("job_id"));
    assertThat(details.get("schema_version").intValue()).isOne();
    assertThat(details.get("connector_revision").intValue()).isEqualTo(2);

    fixture.handle(fixture.changes.command("dataset-end-change"));
    assertThat(error(fixture.handle(DatasetCommands.connector(fixture, change, 1))))
        .isEqualTo("CHANGE_CLOSED");
  }

  @Test
  void displayOrderCanBeSwappedWithoutTouchingData() {
    fixture.published();
    db.sql(
            "INSERT INTO schema_field(project_id,schema_version,field_id,api_name,display_name,display_order,field_type,nullable) VALUES (?,1,CAST(? AS uuid),'body','본문',1,'string',true)")
        .params(fixture.changes.project, BODY)
        .update();
    assertThat(error(fixture.handle(DatasetCommands.metadata(fixture))))
        .isEqualTo("INVALID_SCHEMA");

    var swap = DatasetCommands.metadata(fixture);
    var fields = payload(swap).withArray("fields");
    ((ObjectNode) fields.get(0)).put("display_order", 1);
    fields
        .addObject()
        .put("field_id", BODY)
        .put("display_name", "본문")
        .put("description", "게시물 내용")
        .put("display_order", 0);
    var result = fixture.handle(swap);
    assertThat(status(result)).isEqualTo("SUCCEEDED");
    assertThat(result.get("metadata_revision").intValue()).isEqualTo(2);
    assertThat(result.get("dataset_revision").intValue()).isEqualTo(20);
    assertThat(result.get("change_job_id").isNull()).isTrue();
    assertThat(
            db.sql("SELECT api_name FROM schema_field WHERE project_id=? ORDER BY display_order")
                .param(fixture.changes.project)
                .query(String.class)
                .list())
        .containsExactly("body", "title");

    var stale = swap.deepCopy().put("job_id", UUID.randomUUID().toString());
    assertThat(error(fixture.handle(stale))).isEqualTo("REVISION_CONFLICT");
    DatasetCommands.openRevision(fixture, change);
    var blocked = swap.deepCopy().put("job_id", UUID.randomUUID().toString());
    payload(blocked).put("expected_metadata_revision", 2);
    assertThat(error(fixture.handle(blocked))).isEqualTo("CHANGE_PENDING");
  }

  @Test
  void aDeletedProjectKeepsOnlyWhatBlocksLateWork() {
    fixture.published();
    key();
    var ingested = fixture.recurring("공지");
    fixture.handle(ingested);
    var original = fixture.changes.results(ingested);
    assertThat(status(fixture.handle(DatasetCommands.deleteProject(fixture))))
        .isEqualTo("SUCCEEDED");

    for (String table :
        List.of("api_key", "record", "project_schema", "schema_field", "source_write_guard")) {
      assertThat(count(table)).as(table).isZero();
    }
    assertThatThrownBy(this::key).hasMessageContaining("Project is not active");
    assertThat(error(fixture.handle(fixture.changes.initial()))).isEqualTo("PROJECT_DELETED");
    fixture.handle(ingested);
    assertThat(fixture.changes.results(ingested)).isEqualTo(original);
    assertThat(fixture.changes.records()).isZero();
    assertThat(status(fixture.handle(DatasetCommands.deleteProject(fixture))))
        .isEqualTo("SUCCEEDED");
  }

  @Test
  void deletingAProjectFirstBlocksItsLateFirstChange() {
    assertThat(status(fixture.handle(DatasetCommands.deleteProject(fixture))))
        .isEqualTo("SUCCEEDED");
    assertThat(error(fixture.handle(fixture.changes.initial()))).isEqualTo("PROJECT_DELETED");
  }

  @Test
  void aKeyRequestWaitingForTheDeletionCreatesNoKey() {
    fixture.published();
    var waiting =
        transactions.execute(tx -> {
          fixture.handle(DatasetCommands.deleteProject(fixture));
          var request = CompletableFuture.runAsync(this::key);
          assertThatThrownBy(() -> request.get(500, TimeUnit.MILLISECONDS))
              .isInstanceOf(java.util.concurrent.TimeoutException.class);
          return request;
        });
    assertThatThrownBy(() -> waiting.get(10, TimeUnit.SECONDS))
        .hasMessageContaining("Project is not active");
    assertThat(count("api_key")).isZero();
  }

  private ObjectNode remove(List<UUID> remaining, UUID deleted) {
    return DatasetCommands.updateSources(fixture, true, remaining, deleted);
  }

  private void key() {
    db.sql("INSERT INTO api_key(key_id,project_id,name,secret_hash) VALUES (?,?,'test',?)")
        .params(UUID.randomUUID(), fixture.changes.project, UUID.randomUUID().toString())
        .update();
  }

  private long count(String table) {
    return db.sql("SELECT count(*) FROM " + table + " WHERE project_id=?")
        .param(fixture.changes.project)
        .query(Long.class)
        .single();
  }

  private List<Integer> versions() {
    return db.sql(
            "SELECT schema_version FROM project_schema WHERE project_id=? ORDER BY schema_version")
        .param(fixture.changes.project)
        .query(Integer.class)
        .list();
  }

  private static String status(JsonNode result) {
    return result.get("status").stringValue();
  }

  private static String error(JsonNode result) {
    assertThat(status(result)).isEqualTo("FAILED");
    return result.get("error").get("code").stringValue();
  }
}
