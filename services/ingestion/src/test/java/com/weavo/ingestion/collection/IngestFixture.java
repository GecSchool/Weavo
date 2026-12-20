package com.weavo.ingestion.collection;

import static com.weavo.ingestion.dataset.ChangeFixture.payload;

import com.weavo.extraction.FieldValueProcessor;
import com.weavo.extraction.JavaFieldParser;
import com.weavo.ingestion.collection.application.ArtifactStore;
import com.weavo.ingestion.collection.application.IngestionService;
import com.weavo.ingestion.collection.infrastructure.RecordWriter;
import com.weavo.ingestion.dataset.ChangeFixture;
import com.weavo.ingestion.dataset.DatasetService;
import com.weavo.ingestion.dataset.ProjectDeletionService;
import com.weavo.ingestion.job.CommandHandler;
import com.weavo.ingestion.job.ReceiptService;
import com.weavo.ingestion.schema.SchemaService;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** 실제 DB와 메모리 저장소로 적재를 실행한다. 파서는 테스트가 직접 쓴 코드만 받는다. */
public final class IngestFixture implements AutoCloseable {
  public static final String TITLE = "ba4f9e1e-ae8e-4a3c-9261-dca457848148";
  public static final String BUCKET = "capstone-artifacts";

  /** 테스트가 쓰는 실제 빈 묶음. */
  public record Services(
      JdbcClient db,
      DatasetService datasets,
      SchemaService schemas,
      ReceiptService receipts,
      RecordWriter writer) {}

  public static final class MemoryStore implements ArtifactStore {
    public final Map<String, String> objects = new ConcurrentHashMap<>();
    public volatile boolean down;

    @Override
    public String bucket() {
      return BUCKET;
    }

    @Override
    public Optional<String> read(String key) {
      if (down) throw new UnsupportedOperationException("Storage is down");
      return Optional.ofNullable(objects.get(key));
    }

    @Override
    public void writeJson(String key, String body) {
      if (down) throw new UnsupportedOperationException("Storage is down");
      objects.put(key, body);
    }

    public List<String> sidecars() {
      return objects.keySet().stream().filter(key -> key.startsWith("failures/")).toList();
    }
  }

  public final ChangeFixture changes;
  public final MemoryStore store = new MemoryStore();
  public final UUID source;
  private final Services services;
  private final CommandHandler handler;

  public IngestFixture(Services services) {
    this(services, new JavaFieldParser()::parse);
  }

  public IngestFixture(Services services, FieldValueProcessor.Parser parser) {
    this.services = services;
    this.changes = new ChangeFixture(services.db());
    this.source = ChangeFixture.source(changes.initial(), "target_project_source_ids");
    this.handler =
        new CommandHandler(
            services.datasets(),
            services.schemas(),
            new IngestionService(services.receipts(), services.writer(), store, parser),
            new ProjectDeletionService(services.db(), services.receipts()));
  }

  /** v1이 공개되고 이 출처가 활성인 프로젝트. */
  public void published() {
    changes.publish(1);
    defineTitle(1);
    activate(source, 1);
  }

  public void defineTitle(int version) {
    services
        .db()
        .sql(
            "INSERT INTO schema_field(project_id,schema_version,field_id,api_name,display_name,display_order,field_type,nullable) VALUES (?,?,CAST(? AS uuid),'title','제목',0,'string',true)")
        .params(changes.project, version, TITLE)
        .update();
  }

  public void activate(UUID target, int version) {
    services
        .db()
        .sql(
            "INSERT INTO source_write_guard(project_id,project_source_id,active_schema_version,active_connector_revision) VALUES (?,?,?,2)")
        .params(changes.project, target, version)
        .update();
  }

  /** INITIAL 변경을 열고 v1을 준비한다. */
  public void prepared() {
    handle(changes.initial());
    handle(changes.command("schema.prepare"));
  }

  public ObjectNode recurring(String... titles) {
    return execute("APPEND", null, titles);
  }

  /** 제목마다 목록 항목 하나를 만든다. null이면 제목 요소가 없는 항목이다. */
  public ObjectNode execute(String mode, UUID change, String... titles) {
    var message = changes.command("ingestion.execute");
    var payload = payload(message);
    var collection = UUID.randomUUID();
    var attempt = UUID.randomUUID();
    message.put("parent_job_id", collection.toString());
    payload
        .put("mode", mode)
        .put("change_job_id", change == null ? null : change.toString())
        .put("project_source_id", source.toString());
    String folder = "collections/%s/attempts/%s/".formatted(collection, attempt);
    ((ObjectNode) payload.get("snapshot_ref"))
        .put("bucket", BUCKET)
        .put("key", folder + "manifest.json");

    var html = new StringBuilder("<ul>");
    var manifest =
        JsonMapper.shared()
            .createObjectNode()
            .put("format_version", 1)
            .put("collection_job_id", collection.toString())
            .put("attempt_id", attempt.toString())
            .put("source_id", payload.get("source_id").stringValue());
    var page =
        manifest
            .putArray("list_snapshots")
            .addObject()
            .put("url", "https://school.example/notices")
            .put("captured_at", "2026-11-06T00:00:12Z")
            .put("item_selector", "li");
    page.putObject("object_ref").put("bucket", BUCKET).put("key", folder + "lists/list-0001.html");
    var items = page.putArray("items");
    for (int i = 0; i < titles.length; i++) {
      html.append("<li>");
      if (titles[i] != null) {
        html.append("<b class=\"notice-title\">").append(titles[i]).append("</b>");
      }
      html.append("</li>");
      var item = items.addObject().put("item_index", i).put("sequence_index", i);
      item.putArray("source_urls")
          .addObject()
          .put("project_source_id", source.toString())
          .put("source_url", "https://school.example/notices/" + i);
      item.putArray("details");
    }
    store.objects.put(folder + "lists/list-0001.html", html + "</ul>");
    store.objects.put(folder + "manifest.json", manifest.toString());
    return message;
  }

  public static ObjectNode connector(ObjectNode message) {
    return (ObjectNode) payload(message).get("field_connectors").get(0);
  }

  public static String manifestKey(ObjectNode message) {
    return payload(message).get("snapshot_ref").get("key").stringValue();
  }

  public ObjectNode manifest(ObjectNode message) {
    return (ObjectNode) JsonMapper.shared().readTree(store.objects.get(manifestKey(message)));
  }

  /** 처리하고 ingestion.completed 등 완료 결과의 payload를 반환한다. */
  public JsonNode handle(ObjectNode message) {
    handler.handle(message.toString());
    return completed(message);
  }

  public JsonNode completed(ObjectNode message) {
    return changes.results(message).stream()
        .filter(event -> !"job.issue.detected".equals(event.get("event_type").stringValue()))
        .findFirst()
        .orElseThrow()
        .get("payload");
  }

  public List<JsonNode> issues(ObjectNode message) {
    return changes.results(message).stream()
        .filter(event -> "job.issue.detected".equals(event.get("event_type").stringValue()))
        .map(event -> event.get("payload"))
        .toList();
  }

  /** record_id가 큰 것부터 저장된 제목. */
  public List<String> titles() {
    return services
        .db()
        .sql(
            "SELECT field_values->>'"
                + TITLE
                + "' FROM record WHERE project_id=? ORDER BY record_id DESC")
        .param(changes.project)
        .query(String.class)
        .list();
  }

  public Integer activeVersion() {
    var project = services.receipts().find(changes.project);
    return project == null ? null : project.activeVersion();
  }

  @Override
  public void close() {
    changes.close();
  }
}
