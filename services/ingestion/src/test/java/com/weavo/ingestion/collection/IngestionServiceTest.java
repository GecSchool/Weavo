package com.weavo.ingestion.collection;

import static com.weavo.ingestion.collection.IngestFixture.connector;
import static com.weavo.ingestion.dataset.ChangeFixture.payload;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.weavo.extraction.JavaFieldParser;
import com.weavo.ingestion.collection.IngestFixture.Services;
import com.weavo.ingestion.collection.infrastructure.RecordWriter;
import com.weavo.ingestion.dataset.DatasetService;
import com.weavo.ingestion.job.ReceiptService;
import com.weavo.ingestion.schema.SchemaService;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

@SpringBootTest
class IngestionServiceTest {
  @Autowired JdbcClient db;
  @Autowired DatasetService datasets;
  @Autowired SchemaService schemas;
  @Autowired ReceiptService receipts;
  @Autowired RecordWriter writer;
  private Services services;
  private IngestFixture fixture;

  @BeforeEach
  void open() {
    services = new Services(db, datasets, schemas, receipts, writer);
    fixture = new IngestFixture(services);
  }

  @AfterEach
  void clean() {
    fixture.close();
  }

  @Test
  void theFirstNormalSourcePublishesVersionOne() {
    fixture.prepared();
    var execute = fixture.execute("APPEND", fixture.changes.change, "[공지] 첫째", "둘째");
    var result = fixture.handle(execute);

    assertThat(status(result)).isEqualTo("SUCCEEDED");
    assertThat(result.get("dataset_revision").intValue()).isOne();
    assertThat(result.get("inserted_record_count").intValue()).isEqualTo(2);
    assertThat(fixture.titles()).containsExactly("첫째", "둘째");
    assertThat(fixture.activeVersion()).isOne();
    assertThat(
            db.sql("SELECT schema_metadata_revision FROM project_data_state WHERE project_id=?")
                .param(fixture.changes.project)
                .query(Long.class)
                .single())
        .isZero();
    assertThat(
            db.sql(
                    "SELECT source_url FROM record WHERE project_id=? ORDER BY record_id DESC LIMIT 1")
                .param(fixture.changes.project)
                .query(String.class)
                .single())
        .isEqualTo("https://school.example/notices/0");

    var end = fixture.handle(fixture.changes.command("dataset-end-change"));
    assertThat(end.get("committed_appends").get(0).get("job_id")).isEqualTo(execute.get("job_id"));
    assertThat(status(fixture.handle(fixture.recurring("셋째")))).isEqualTo("SUCCEEDED");
    assertThat(fixture.titles()).first().isEqualTo("셋째");
  }

  @Test
  void anInitialSourceWithOneFailedRowPublishesNothing() {
    fixture.prepared();
    var result = fixture.handle(fixture.execute("APPEND", fixture.changes.change, "정상", null));

    assertThat(error(result)).isEqualTo("FIELD_EXTRACTION_FAILED");
    assertThat(result.get("normal_extracted_record_count").intValue()).isOne();
    assertThat(result.get("dataset_revision").isNull()).isTrue();
    assertThat(fixture.changes.records()).isZero();
    assertThat(fixture.activeVersion()).isNull();
  }

  @Test
  void recurringCollectionKeepsNormalRowsAndReportsTheFailedOnes() {
    fixture.published();
    var execute = fixture.recurring("정상", "깨진 글");
    parser(
        execute,
        "if (rawValues.get(0).startsWith(\"깨진\")) throw new IllegalStateException(); return rawValues.get(0);");
    var result = fixture.handle(execute);

    assertThat(status(result)).isEqualTo("SUCCEEDED");
    assertThat(result.get("error").isNull()).isTrue();
    assertThat(result.get("invalid_record_count").intValue()).isOne();
    assertThat(fixture.titles()).containsExactly("정상");
    var issue = fixture.issues(execute).getFirst();
    assertThat(issue.get("error").get("code").stringValue()).isEqualTo("PARSER_FAILED");
    assertThat(issue.get("field_ids").get(0).stringValue()).isEqualTo(IngestFixture.TITLE);
    var evidence = issue.get("error").get("failure_evidence").get(0);
    var sidecar = fixture.store.objects.get(evidence.get("ref").get("key").stringValue());
    assertThat(sidecar).contains("깨진 글");
    assertThat(fixture.changes.results(execute).toString()).doesNotContain("깨진 글");
  }

  @Test
  void aRequiredNullDropsOnlyItsRow() {
    fixture.published();
    db.sql("UPDATE schema_field SET nullable=false WHERE project_id=?")
        .param(fixture.changes.project)
        .update();
    var execute = required(fixture.recurring("정상", "없음"));
    assertThat(status(fixture.handle(execute))).isEqualTo("SUCCEEDED");
    assertThat(fixture.titles()).containsExactly("정상");
    assertThat(fixture.issues(execute)).isEmpty();

    var none = required(fixture.recurring("없음", "없음"));
    var result = fixture.handle(none);
    assertThat(error(result)).isEqualTo("EMPTY_EXTRACTION");
    assertThat(result.get("normal_extracted_record_count").intValue()).isZero();
    assertThat(result.get("error").get("details").get("null_skipped_record_count").intValue())
        .isEqualTo(2);
    assertThat(fixture.changes.records()).isOne();
  }

  @Test
  void alreadyStoredValuesAreSkippedButEqualNewRowsAreKept() {
    fixture.published();
    fixture.handle(fixture.recurring("같은 제목", "같은 제목"));
    assertThat(fixture.changes.records()).isEqualTo(2);
    var result = fixture.handle(fixture.recurring("같은 제목", "같은 제목"));
    assertThat(status(result)).isEqualTo("SUCCEEDED");
    assertThat(result.get("normal_extracted_record_count").intValue()).isEqualTo(2);
    assertThat(result.get("inserted_record_count").intValue()).isZero();
    assertThat(result.get("duplicate_record_count").intValue()).isEqualTo(2);
    assertThat(fixture.changes.records()).isEqualTo(2);
  }

  @Test
  void anApprovedSourceBecomesPublicWithItsFirstRows() {
    fixture.changes.publish(1);
    fixture.defineTitle(1);
    fixture.handle(fixture.changes.command("dataset-begin-change"));
    var early = fixture.handle(fixture.recurring("아직 승인 적재 전"));
    assertThat(error(early)).isEqualTo("STALE_CONNECTOR_REVISION");

    var added =
        fixture.handle(fixture.execute("APPROVED_SOURCE_APPEND", fixture.changes.change, "추가 출처"));
    assertThat(status(added)).isEqualTo("SUCCEEDED");
    assertThat(added.get("dataset_revision").intValue()).isEqualTo(21);
    assertThat(status(fixture.handle(fixture.recurring("다음 글")))).isEqualTo("SUCCEEDED");
  }

  @Test
  void preparedRowsStayOutOfThePublicVersion() {
    fixture.published();
    fixture.handle(fixture.recurring("공개 글"));
    fixture.handle(IngestProbe.revision(fixture));
    var prepare = fixture.changes.command("schema.prepare");
    payload(prepare).put("schema_version", 2);
    fixture.handle(prepare);
    var execute = fixture.execute("PREPARE", fixture.changes.change, "공개 글");
    payload(execute).put("schema_version", 2);
    var result = fixture.handle(execute);

    assertThat(status(result)).isEqualTo("SUCCEEDED");
    assertThat(result.get("dataset_revision").isNull()).isTrue();
    assertThat(fixture.activeVersion()).isOne();
    assertThat(
            db.sql("SELECT prepare_job_id FROM record WHERE project_id=? AND schema_version=2")
                .param(fixture.changes.project)
                .query(UUID.class)
                .list())
        .containsExactly(UUID.fromString(execute.get("job_id").stringValue()));
  }

  @Test
  void onlyParticipatingItemsAndTheirOwnDetailsAreRead() throws IOException {
    var command = (ObjectNode) JsonMapper.shared().readTree(file("command.json"));
    var template = fixture.recurring("무시");
    template.set("parent_job_id", command.get("parent_job_id"));
    var body = payload(command);
    body.put("project_id", fixture.changes.project.toString());
    template.set("payload", body);
    String folder = IngestFixture.manifestKey(template).replace("manifest.json", "");
    fixture.store.objects.put(folder + "manifest.json", file("manifest.json"));
    fixture.store.objects.put(folder + "lists/list-0001.html", file("list-0001.html"));
    fixture.store.objects.put(folder + "details/detail-0001.html", file("detail-0001.html"));
    var source = UUID.fromString(body.get("project_source_id").stringValue());
    fixture.changes.publish(1);
    fixture.defineTitle(1);
    fixture.activate(source, 1);
    db.sql(
            "INSERT INTO schema_field(project_id,schema_version,field_id,api_name,display_name,display_order,field_type,nullable) VALUES (?,1,'f1109132-a764-4415-a221-e0757bf0b112','body','본문',1,'string',true)")
        .param(fixture.changes.project)
        .update();

    assertThat(status(fixture.handle(template))).isEqualTo("SUCCEEDED");
    assertThat(fixture.titles()).containsExactly("수강신청 안내");
    assertThat(
            db.sql(
                    "SELECT field_values->>'f1109132-a764-4415-a221-e0757bf0b112' FROM record WHERE project_id=?")
                .param(fixture.changes.project)
                .query(String.class)
                .single())
        .isEqualTo("신청은 월요일부터 가능합니다.");
  }

  @Test
  void itemsTheCrawlerMarkedAsFailedAreNotLoaded() {
    fixture.published();
    var execute = fixture.recurring("실패 표시", "정상");
    var manifest = fixture.manifest(execute);
    ((ObjectNode) manifest.get("list_snapshots").get(0).get("items").get(0))
        .putArray("failed_project_source_ids")
        .add(fixture.source.toString());
    fixture.store.objects.put(IngestFixture.manifestKey(execute), manifest.toString());
    assertThat(fixture.handle(execute).get("normal_extracted_record_count").intValue()).isOne();
    assertThat(fixture.titles()).containsExactly("정상");
  }

  @Test
  void anItemIndexOutsideTheSavedPageIsNotReplacedByAnotherItem() {
    fixture.published();
    var execute = fixture.recurring("하나");
    var manifest = fixture.manifest(execute);
    ((ObjectNode) manifest.get("list_snapshots").get(0).get("items").get(0)).put("item_index", 1);
    fixture.store.objects.put(IngestFixture.manifestKey(execute), manifest.toString());
    var result = fixture.handle(execute);
    assertThat(error(result)).isEqualTo("SNAPSHOT_READ_FAILED");
    assertThat(result.get("normal_extracted_record_count").isNull()).isTrue();
  }

  @Test
  void rejectsListObjectsFromADifferentBucket() {
    fixture.published();
    var execute = fixture.recurring("공지");
    var manifest = fixture.manifest(execute);
    ((ObjectNode) manifest.at("/list_snapshots/0/object_ref")).put("bucket", "another-bucket");
    fixture.store.objects.put(IngestFixture.manifestKey(execute), manifest.toString());

    assertThat(error(fixture.handle(execute))).isEqualTo("SNAPSHOT_READ_FAILED");
    assertThat(fixture.changes.records()).isZero();
  }

  @Test
  void rejectsAnOutdatedConnectorOrDefinition() {
    fixture.published();
    var stale = fixture.recurring("공지");
    payload(stale).put("connector_revision", 1);
    assertThat(error(fixture.handle(stale))).isEqualTo("STALE_CONNECTOR_REVISION");

    var different = fixture.recurring("공지");
    ((ObjectNode) payload(different).get("schema").get("fields").get(0)).put("type", "number");
    assertThat(error(fixture.handle(different))).isEqualTo("REVISION_CONFLICT");

    db.sql("UPDATE source_write_guard SET deleted_at=now() WHERE project_id=?")
        .param(fixture.changes.project)
        .update();
    assertThat(error(fixture.handle(fixture.recurring("공지")))).isEqualTo("SOURCE_DELETED");
    assertThat(fixture.changes.records()).isZero();
  }

  @Test
  void aStorageOutageLeavesTheCommandForRedelivery() {
    fixture.published();
    var execute = fixture.recurring("공지");
    fixture.store.down = true;
    assertThatThrownBy(() -> fixture.handle(execute)).isInstanceOf(RuntimeException.class);
    assertThat(fixture.changes.results(execute)).isEmpty();
    fixture.store.down = false;
    assertThat(status(fixture.handle(execute))).isEqualTo("SUCCEEDED");
  }

  @Test
  void aChangeClosedDuringExtractionBlocksTheWrite() {
    var real = new JavaFieldParser();
    var holder = new IngestFixture[1];
    try (var closing =
        new IngestFixture(
            services,
            (code, values) -> {
              holder[0].handle(holder[0].changes.command("dataset-end-change"));
              return real.parse(code, values);
            })) {
      holder[0] = closing;
      closing.prepared();
      var execute = closing.execute("APPEND", closing.changes.change, "늦은 글");
      assertThat(error(closing.handle(execute))).isEqualTo("CHANGE_CLOSED");
      assertThat(closing.changes.records()).isZero();
      assertThat(closing.activeVersion()).isNull();
    }
  }

  @Test
  void simultaneousDeliveriesWriteOnce() {
    fixture.published();
    var execute = fixture.recurring("하나", "둘");
    var first = CompletableFuture.runAsync(() -> fixture.handle(execute));
    var second = CompletableFuture.runAsync(() -> fixture.handle(execute));
    CompletableFuture.allOf(first, second).join();
    assertThat(fixture.changes.records()).isEqualTo(2);
    assertThat(fixture.changes.results(execute)).hasSize(1);
  }

  private static ObjectNode required(ObjectNode message) {
    ((ObjectNode) payload(message).get("schema").get("fields").get(0)).put("nullable", false);
    parser(message, "return rawValues.get(0).equals(\"없음\") ? null : rawValues.get(0);");
    return message;
  }

  private static void parser(ObjectNode message, String code) {
    connector(message).putObject("parser").put("code", code);
  }

  private static String file(String name) throws IOException {
    try (var in = IngestionServiceTest.class.getResourceAsStream("/notices/" + name)) {
      return new String(in.readAllBytes(), StandardCharsets.UTF_8);
    }
  }

  private static String status(JsonNode result) {
    return result.get("status").stringValue();
  }

  private static String error(JsonNode result) {
    assertThat(status(result)).isEqualTo("FAILED");
    return result.get("error").get("code").stringValue();
  }
}
