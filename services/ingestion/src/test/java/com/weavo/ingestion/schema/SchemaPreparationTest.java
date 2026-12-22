package com.weavo.ingestion.schema;

import static com.weavo.ingestion.dataset.ChangeFixture.payload;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.weavo.ingestion.dataset.ChangeFixture;
import com.weavo.ingestion.job.CommandHandler;
import com.weavo.ingestion.query.SchemaQuery;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

@SpringBootTest
class SchemaPreparationTest {
  @Autowired JdbcClient db;
  @Autowired CommandHandler handler;
  @Autowired SchemaQuery schemas;
  private ChangeFixture fixture;

  @BeforeEach
  void open() {
    fixture = new ChangeFixture(db);
  }

  @AfterEach
  void clean() {
    fixture.close();
  }

  @Test
  void storesTheApprovedDefinitionWithoutPublishingIt() {
    handle(fixture.initial());
    var prepare = fixture.command("schema.prepare");
    var second = addField(prepare, "views", 1);
    field(prepare, 0).put("display_order", 2).put("description", "공지 제목");

    var result = handle(prepare);

    assertThat(result.path("status").stringValue()).isEqualTo("SUCCEEDED");
    assertThat(result.get("error").isNull()).isTrue();
    var stored = schemas.prepared(fixture.project, 1).orElseThrow().fields();
    assertThat(stored).extracting(SchemaQuery.Field::displayOrder).containsExactly(1, 2);
    assertThat(stored.getFirst().fieldId()).isEqualTo(second);
    assertThat(stored.getLast().description()).isEqualTo("공지 제목");
    assertThat(schemas.active(java.util.List.of(fixture.project)).getFirst().isPublic()).isFalse();
  }

  @Test
  void redeliveryKeepsTheOriginalEvent() {
    handle(fixture.initial());
    var prepare = fixture.command("schema.prepare");
    handle(prepare);
    var original = fixture.results(prepare).getFirst();
    handler.handle(prepare.toString());
    assertThat(fixture.results(prepare)).containsExactly(original);
  }

  @Test
  void theSameChangeCannotReplaceItsDefinition() {
    handle(fixture.initial());
    handle(fixture.command("schema.prepare"));
    assertThat(handle(fixture.command("schema.prepare")).path("status").stringValue())
        .isEqualTo("SUCCEEDED");

    var different = fixture.command("schema.prepare");
    field(different, 0).put("display_name", "다른 제목");
    assertThat(error(handle(different))).isEqualTo("REVISION_CONFLICT");
    assertThat(schemas.prepared(fixture.project, 1).orElseThrow().fields().getFirst().displayName())
        .isEqualTo("제목");
  }

  @Test
  void aNewInitialChangeReusesOnlyTheIdenticalDefinition() {
    handle(fixture.initial());
    handle(fixture.command("schema.prepare"));
    handle(fixture.command("dataset-end-change"));
    var next = UUID.randomUUID();
    handle(withChange(fixture.initial(), next));

    var different = fixture.command("schema.prepare", next);
    field(different, 0).put("nullable", false);
    assertThat(error(handle(different))).isEqualTo("REVISION_CONFLICT");
    assertThat(owner(1)).isEqualTo(fixture.change);

    assertThat(handle(fixture.command("schema.prepare", next)).path("status").stringValue())
        .isEqualTo("SUCCEEDED");
    assertThat(owner(1)).isEqualTo(next);
  }

  @Test
  void aNewRevisionDiscardsTheAbandonedPreparation() {
    fixture.publish(1);
    var source = UUID.randomUUID();
    fixture.record(source);
    handle(revision(fixture.change));
    handle(version(fixture.command("schema.prepare"), 2));
    db.sql(
            "INSERT INTO record(project_id,project_source_id,schema_version,prepare_job_id,field_values,collected_at) VALUES (?,?,2,?,'{}',now())")
        .params(fixture.project, source, UUID.randomUUID())
        .update();
    handle(fixture.command("dataset-end-change"));
    var next = UUID.randomUUID();
    handle(revision(next));
    var prepare = version(fixture.command("schema.prepare", next), 2);
    field(prepare, 0).put("api_name", "headline");

    assertThat(handle(prepare).path("status").stringValue()).isEqualTo("SUCCEEDED");
    assertThat(owner(2)).isEqualTo(next);
    assertThat(fixture.records()).isOne();
    assertThat(
            db.sql("SELECT api_name FROM schema_field WHERE project_id=? AND schema_version=2")
                .param(fixture.project)
                .query(String.class)
                .list())
        .containsExactly("headline");
    assertThat(
            db.sql("SELECT active_schema_version FROM project_data_state WHERE project_id=?")
                .param(fixture.project)
                .query(Integer.class)
                .single())
        .isOne();
  }

  @Test
  void rejectsRequestsOutsideTheOpenChange() {
    assertThat(error(handle(fixture.command("schema.prepare")))).isEqualTo("REVISION_CONFLICT");
    handle(fixture.initial());
    assertThat(error(handle(version(fixture.command("schema.prepare"), 2))))
        .isEqualTo("REVISION_CONFLICT");
    db.sql("UPDATE project_data_state SET write_state='DELETED' WHERE project_id=?")
        .param(fixture.project)
        .update();
    assertThat(error(handle(fixture.command("schema.prepare")))).isEqualTo("PROJECT_DELETED");
    assertThat(schemas.prepared(fixture.project, 1)).isEmpty();
  }

  @Test
  void aSourceChangeHasNoSchemaToPrepare() {
    fixture.publish(1);
    handle(fixture.command("dataset-begin-change"));
    assertThat(error(handle(fixture.command("schema.prepare")))).isEqualTo("REVISION_CONFLICT");
  }

  @Test
  void rejectsIncompleteOrDuplicatedFields() {
    handle(fixture.initial());
    var missing = fixture.command("schema.prepare");
    field(missing, 0).remove("description");
    assertThat(error(handle(missing))).isEqualTo("INVALID_SCHEMA");

    var duplicated = fixture.command("schema.prepare");
    addField(duplicated, "title", 1);
    assertThat(error(handle(duplicated))).isEqualTo("INVALID_SCHEMA");

    var empty = fixture.command("schema.prepare");
    ((ObjectNode) payload(empty).get("schema")).putArray("fields");
    assertThat(error(handle(empty))).isEqualTo("INVALID_SCHEMA");

    var unknownType = fixture.command("schema.prepare");
    field(unknownType, 0).put("type", "money");
    assertThatThrownBy(() -> handler.handle(unknownType.toString()))
        .isInstanceOf(RuntimeException.class);
    assertThat(fixture.results(unknownType)).isEmpty();
    assertThat(schemas.prepared(fixture.project, 1)).isEmpty();
  }

  private ObjectNode revision(UUID change) {
    var begin = withChange(fixture.initial(), change);
    payload(begin)
        .put("change_type", "SCHEMA_REVISION")
        .put("expected_schema_version", 1)
        .put("target_schema_version", 2);
    ((ObjectNode) payload(begin).get("target_connector_revisions").get(0)).put("schema_version", 2);
    return begin;
  }

  private static ObjectNode withChange(ObjectNode message, UUID change) {
    payload(message).put("change_job_id", change.toString());
    return message.put("parent_job_id", change.toString());
  }

  private static ObjectNode version(ObjectNode message, int version) {
    payload(message).put("schema_version", version);
    return message;
  }

  private static ObjectNode field(ObjectNode message, int index) {
    return (ObjectNode) payload(message).get("schema").get("fields").get(index);
  }

  static UUID addField(ObjectNode message, String name, int order) {
    var id = UUID.randomUUID();
    var copy = field(message, 0).deepCopy();
    copy.put("field_id", id.toString()).put("api_name", name).put("display_order", order);
    ((tools.jackson.databind.node.ArrayNode) payload(message).get("schema").get("fields"))
        .add(copy);
    return id;
  }

  private UUID owner(int version) {
    return db.sql(
            "SELECT change_job_id FROM project_schema WHERE project_id=? AND schema_version=?")
        .params(fixture.project, version)
        .query(UUID.class)
        .single();
  }

  private JsonNode handle(ObjectNode message) {
    handler.handle(message.toString());
    assertThat(fixture.results(message)).hasSize(1);
    return fixture.results(message).getFirst().get("payload");
  }

  private static String error(JsonNode result) {
    assertThat(result.path("status").stringValue()).isEqualTo("FAILED");
    return result.path("error").path("code").stringValue();
  }
}
