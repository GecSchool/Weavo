package com.weavo.ingestion.dataset;

import static com.weavo.worker.infrastructure.messaging.MessageValidation.array;
import static com.weavo.worker.infrastructure.messaging.MessageValidation.choice;
import static com.weavo.worker.infrastructure.messaging.MessageValidation.invalid;
import static com.weavo.worker.infrastructure.messaging.MessageValidation.member;
import static com.weavo.worker.infrastructure.messaging.MessageValidation.nonnegative;
import static com.weavo.worker.infrastructure.messaging.MessageValidation.positive;
import static com.weavo.worker.infrastructure.messaging.MessageValidation.positiveInt;
import static com.weavo.worker.infrastructure.messaging.MessageValidation.uuid;

import com.weavo.ingestion.job.Command;
import com.weavo.ingestion.job.ReceiptService;
import com.weavo.ingestion.job.ReceiptService.Outcome;
import com.weavo.ingestion.job.ReceiptService.Project;
import com.weavo.ingestion.job.ReceiptService.Source;
import com.weavo.ingestion.job.Rejected;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/** dataset.apply를 처리한다. 승인 변경의 모든 쓰기는 BEGIN_CHANGE로 연 가드를 확인한다. */
@Service
public class DatasetService {
  private static final Set<String> TYPES = Set.of("INITIAL", "SOURCE_CHANGE", "SCHEMA_REVISION");
  private static final String PAYLOAD = "$.payload";

  private record Guard(String status, String deletions) {}

  private record Begin(
      String type,
      Integer expected,
      int target,
      Set<UUID> sources,
      Set<UUID> additions,
      Set<UUID> deletions,
      Set<UUID> revisions,
      boolean sameVersion,
      JsonNode pending) {}

  private final JdbcClient db;
  private final ReceiptService receipts;
  private final DatasetWriter writer;

  public DatasetService(JdbcClient db, ReceiptService receipts, DatasetWriter writer) {
    this.writer = writer;
    this.db = db;
    this.receipts = receipts;
  }

  public void apply(Command command) {
    var payload = command.payload();
    String operation = member(payload, "operation", PAYLOAD, false).asString();
    switch (operation) {
      case "BEGIN_CHANGE" -> {
        var change = id(payload, "change_job_id");
        var request = begin(payload);
        receipts.process(
            command,
            true,
            project ->
                outcome(
                    project,
                    command,
                    operation,
                    change,
                    request.target(),
                    result -> {
                      open(project, change, request);
                      describe(result, project, "OPEN", null);
                    }));
      }
      case "END_CHANGE" -> {
        var change = id(payload, "change_job_id");
        var disposition =
            choice(
                member(payload, "disposition", PAYLOAD, false),
                PAYLOAD + ".disposition",
                Set.of("COMPLETED", "ABANDONED"));
        receipts.process(
            command,
            false,
            project ->
                outcome(
                    project,
                    command,
                    operation,
                    change,
                    null,
                    result -> close(project, change, disposition, result)));
      }
      case "UPDATE_SOURCES" -> {
        var request = sources(payload);
        if (!list(payload, "prepared_results").isEmpty()) invalid(PAYLOAD + ".prepared_results");
        applySources(
            command,
            operation,
            request,
            (project, result) ->
                result.put("deleted_record_count", writer.removeSources(project, request)));
      }
      case "REPLACE" -> {
        var request = replacement(payload);
        applySources(
            command,
            operation,
            request.sources(),
            (project, result) -> writer.replace(project, request));
      }
      case "SET_CONNECTOR_REVISION" -> setConnector(command, operation);
      case "UPDATE_SCHEMA_METADATA" -> updateMetadata(command, operation);
      default -> invalid(PAYLOAD + ".operation");
    }
  }

  private void applySources(
      Command command,
      String operation,
      DatasetWriter.Sources request,
      BiConsumer<Project, ObjectNode> work) {
    receipts.process(
        command,
        false,
        project -> {
          var outcome =
              outcome(
                  project,
                  command,
                  operation,
                  request.change(),
                  request.target(),
                  result -> work.accept(project, result));
          describePublic(outcome.payload(), command.projectId());
          return outcome;
        });
  }

  private void setConnector(Command command, String operation) {
    var payload = command.payload();
    var scope =
        choice(
            member(payload, "guard_scope", PAYLOAD, false),
            PAYLOAD + ".guard_scope",
            Set.of("ACTIVE", "CHANGE"));
    var change = member(payload, "change_job_id", PAYLOAD, true);
    if ("ACTIVE".equals(scope) != change.isNull()) invalid(PAYLOAD + ".change_job_id");
    var request =
        new DatasetWriter.Connector(
            change.isNull() ? null : id(payload, "change_job_id"),
            id(payload, "project_source_id"),
            number(payload, "schema_version"),
            number(payload, "expected_connector_revision"),
            number(payload, "connector_revision"));
    receipts.process(
        command,
        false,
        project -> {
          var outcome =
              outcome(
                  project,
                  command,
                  operation,
                  request.change(),
                  request.schemaVersion(),
                  result -> {
                    result
                        .put("project_source_id", request.source().toString())
                        .put("guard_scope", scope)
                        .put("schema_version", request.schemaVersion())
                        .putNull("connector_revision");
                    writer.setConnector(project, request, result);
                  });
          return new Outcome(
              operation,
              request.change(),
              request.schemaVersion(),
              outcome.succeeded(),
              outcome.eventType(),
              outcome.payload(),
              new Source(request.source(), request.revision(), null),
              List.of());
        });
  }

  private void updateMetadata(Command command, String operation) {
    var payload = command.payload();
    if (!member(payload, "change_job_id", PAYLOAD, true).isNull()) {
      invalid(PAYLOAD + ".change_job_id");
    }
    int version = number(payload, "expected_schema_version");
    var expected = member(payload, "expected_metadata_revision", PAYLOAD, false);
    nonnegative(expected, PAYLOAD + ".expected_metadata_revision", false);
    var fields = new ArrayList<DatasetWriter.Display>();
    for (var field : list(payload, "fields")) {
      var name = member(field, "display_name", PAYLOAD, false);
      var description = member(field, "description", PAYLOAD, true);
      var order = member(field, "display_order", PAYLOAD, false);
      nonnegative(order, PAYLOAD + ".fields[].display_order", false);
      if (!name.isString() || !(description.isNull() || description.isString())) {
        invalid(PAYLOAD + ".fields[]");
      }
      fields.add(
          new DatasetWriter.Display(
              id(field, "field_id"),
              name.stringValue(),
              description.isNull() ? null : description.stringValue(),
              order.intValue()));
    }
    receipts.process(
        command,
        false,
        project -> {
          var outcome =
              outcome(
                  project,
                  command,
                  operation,
                  null,
                  version,
                  result -> writer.updateMetadata(project, version, expected.longValue(), fields));
          describePublic(outcome.payload(), command.projectId());
          var revision = writer.metadataRevision(command.projectId());
          if (revision != null) outcome.payload().put("metadata_revision", revision);
          return outcome;
        });
  }

  // 실패해도 그대로 유지된 현재 공개 상태를 알려준다.
  private void describePublic(ObjectNode result, UUID id) {
    var project = receipts.find(id);
    result.put("schema_version", project == null ? null : project.activeVersion());
    result.put("dataset_revision", project == null ? null : project.publicRevision());
    var active = result.putArray("active_project_source_ids");
    writer.activeSources(id).forEach(source -> active.add(source.toString()));
  }

  private void open(Project project, UUID change, Begin request) {
    requireWritable(project);
    var existing = guard(project.id(), change);
    if (existing != null) {
      throw "CLOSED".equals(existing.status())
          ? new Rejected("CHANGE_CLOSED", "이미 종료된 변경입니다.")
          : new Rejected("CHANGE_PENDING", "이미 시작된 변경입니다.");
    }
    boolean pending =
        db.sql("SELECT EXISTS(SELECT 1 FROM change_guard WHERE project_id=? AND status='OPEN')")
            .param(project.id())
            .query(Boolean.class)
            .single();
    if (pending) throw new Rejected("CHANGE_PENDING", "진행 중인 다른 변경이 있습니다.");
    if (!Objects.equals(project.activeVersion(), request.expected())) {
      throw new Rejected("REVISION_CONFLICT", "공개 스키마 버전이 요청과 다릅니다.");
    }
    verifyTargets(project, request);
    db.sql(
            """
            INSERT INTO change_guard(project_id,change_job_id,change_type,status,expected_schema_version,target_schema_version,
                target_project_source_ids,add_project_source_ids,delete_project_source_ids,pending_connector_revisions)
            VALUES (?,?,?,'OPEN',?,?,CAST(? AS jsonb),CAST(? AS jsonb),CAST(? AS jsonb),CAST(? AS jsonb))
            """)
        .params(
            project.id(),
            change,
            request.type(),
            request.expected(),
            request.target(),
            json(request.sources()),
            json(request.additions()),
            json(request.deletions()),
            request.pending().toString())
        .update();
    db.sql("UPDATE project_data_state SET open_change_job_id=? WHERE project_id=?")
        .params(change, project.id())
        .update();
  }

  private void verifyTargets(Project project, Begin request) {
    boolean sourceChange = "SOURCE_CHANGE".equals(request.type());
    var split = new LinkedHashSet<>(request.additions());
    split.addAll(request.deletions());
    boolean valid =
        !request.sources().isEmpty()
            && request.sameVersion()
            && (sourceChange
                ? split.equals(request.sources())
                    && split.size() == request.additions().size() + request.deletions().size()
                : split.isEmpty())
            && request.revisions().equals(sourceChange ? request.additions() : request.sources());
    int next =
        switch (request.type()) {
          case "SCHEMA_REVISION" -> request.expected() == null ? -1 : request.expected() + 1;
          case "SOURCE_CHANGE" -> request.expected() == null ? 1 : request.expected();
          default -> request.expected() == null ? 1 : -1;
        };
    // 공개 전에는 승인된 v1이 있는 프로젝트의 출처 삭제만 SOURCE_CHANGE로 시작한다.
    if (sourceChange && request.expected() == null) {
      valid &=
          request.additions().isEmpty()
              && db.sql(
                      "SELECT EXISTS(SELECT 1 FROM project_schema WHERE project_id=? AND schema_version=1)")
                  .param(project.id())
                  .query(Boolean.class)
                  .single();
    }
    if (!valid || next != request.target()) {
      throw new Rejected("INVALID_CHANGE", "변경 종류와 대상 출처 또는 버전이 맞지 않습니다.");
    }
    boolean deleted =
        db.sql(
                """
                SELECT EXISTS(SELECT 1 FROM source_write_guard
                    WHERE project_id=? AND deleted_at IS NOT NULL AND project_source_id=ANY(?::uuid[]))
                """)
            .params(
                project.id(), request.sources().stream().map(UUID::toString).toArray(String[]::new))
            .query(Boolean.class)
            .single();
    if (deleted) throw new Rejected("SOURCE_DELETED", "이미 삭제된 출처가 포함되어 있습니다.");
  }

  private void close(Project project, UUID change, String disposition, ObjectNode result) {
    requireWritable(project);
    var guard = guard(project.id(), change);
    if (guard == null) throw new Rejected("REVISION_CONFLICT", "시작된 변경을 찾을 수 없습니다.");
    if ("CLOSED".equals(guard.status())) {
      throw new Rejected("CHANGE_CLOSED", "이미 종료된 변경입니다.");
    }
    var replaced = committed(project.id(), change, "REPLACE");
    if (replaced != null && "ABANDONED".equals(disposition)) {
      throw new Rejected(
          "ALREADY_APPLIED",
          "이미 적용된 변경은 포기할 수 없습니다.",
          Map.of("applied_job_id", replaced.toString()));
    }
    db.sql(
            "UPDATE change_guard SET status='CLOSED',disposition=? WHERE project_id=? AND change_job_id=?")
        .params(disposition, project.id(), change)
        .update();
    db.sql("UPDATE project_data_state SET open_change_job_id=NULL WHERE project_id=?")
        .param(project.id())
        .update();

    describe(result, project, "CLOSED", disposition);
    result.put("replace_committed", replaced != null);
    var appends = (ArrayNode) result.get("committed_appends");
    db.sql(
            """
            SELECT DISTINCT ON (project_source_id) project_source_id,job_id FROM ingestion_receipt
            WHERE project_id=? AND change_job_id=? AND status='SUCCEEDED'
              AND operation_or_mode IN ('APPEND','APPROVED_SOURCE_APPEND') AND project_source_id IS NOT NULL
            ORDER BY project_source_id,job_id
            """)
        .params(project.id(), change)
        .query(row -> {
          commit(appends, row.getString("project_source_id"), row.getString("job_id"));
        });
    var removal = committed(project.id(), change, "UPDATE_SOURCES");
    if (removal != null) {
      var deletions = (ArrayNode) result.get("committed_deletions");
      for (var source : JsonMapper.shared().readTree(guard.deletions())) {
        commit(deletions, source.stringValue(), removal.toString());
      }
    }
  }

  private static void commit(ArrayNode target, String source, String job) {
    target.addObject().put("project_source_id", source).put("job_id", job);
  }

  private UUID committed(UUID project, UUID change, String operation) {
    return db.sql(
            "SELECT job_id FROM ingestion_receipt WHERE project_id=? AND change_job_id=? AND operation_or_mode=? AND status='SUCCEEDED' LIMIT 1")
        .params(project, change, operation)
        .query(UUID.class)
        .optional()
        .orElse(null);
  }

  private Guard guard(UUID project, UUID change) {
    return db.sql(
            "SELECT status,delete_project_source_ids::text AS deletions FROM change_guard WHERE project_id=? AND change_job_id=?")
        .params(project, change)
        .query((row, n) -> new Guard(row.getString("status"), row.getString("deletions")))
        .optional()
        .orElse(null);
  }

  private static void requireWritable(Project project) {
    if (project == null) throw new Rejected("REVISION_CONFLICT", "시작된 변경을 찾을 수 없습니다.");
    if (!project.writable()) throw new Rejected("PROJECT_DELETED", "삭제 중인 프로젝트입니다.");
  }

  private static void describe(
      ObjectNode result, Project project, String state, String disposition) {
    result.put("change_state", state).put("disposition", disposition);
    result.putArray("committed_appends");
    result.putArray("committed_deletions");
    result.put("replace_committed", false);
    result.put("dataset_revision", project.publicRevision());
  }

  private static Outcome outcome(
      Project project,
      Command command,
      String operation,
      UUID change,
      Integer version,
      Consumer<ObjectNode> work) {
    var result =
        JsonMapper.shared()
            .createObjectNode()
            .put("project_id", command.projectId().toString())
            .put("change_job_id", change == null ? null : change.toString())
            .put("operation", operation);
    boolean succeeded = Rejected.capture(result, () -> work.accept(result));
    return new Outcome(operation, change, version, succeeded, "dataset.applied", result);
  }

  private static Begin begin(JsonNode payload) {
    var type =
        choice(member(payload, "change_type", PAYLOAD, false), PAYLOAD + ".change_type", TYPES);
    var expected = member(payload, "expected_schema_version", PAYLOAD, true);
    positive(expected, PAYLOAD + ".expected_schema_version", true);
    var target = member(payload, "target_schema_version", PAYLOAD, false);
    positiveInt(target, PAYLOAD + ".target_schema_version");
    var pending =
        array(
            member(payload, "target_connector_revisions", PAYLOAD, false),
            PAYLOAD + ".target_connector_revisions");
    var revisions = new LinkedHashSet<UUID>();
    boolean sameVersion = true;
    for (var item : pending) {
      String path = PAYLOAD + ".target_connector_revisions[]";
      var version = member(item, "schema_version", path, false);
      positiveInt(version, path + ".schema_version");
      positiveInt(member(item, "connector_revision", path, false), path + ".connector_revision");
      sameVersion &= version.intValue() == target.intValue();
      sameVersion &= revisions.add(id(item, "project_source_id"));
    }
    return new Begin(
        type,
        expected.isNull() ? null : expected.intValue(),
        target.intValue(),
        ids(payload, "target_project_source_ids"),
        ids(payload, "add_project_source_ids"),
        ids(payload, "delete_project_source_ids"),
        revisions,
        sameVersion,
        pending);
  }

  private static DatasetWriter.Sources sources(JsonNode payload) {
    var expected = member(payload, "expected_schema_version", PAYLOAD, true);
    positive(expected, PAYLOAD + ".expected_schema_version", true);
    return new DatasetWriter.Sources(
        id(payload, "change_job_id"),
        expected.isNull() ? null : expected.intValue(),
        number(payload, "target_schema_version"),
        ids(payload, "final_project_source_ids"),
        ids(payload, "delete_project_source_ids"));
  }

  private static DatasetWriter.Replacement replacement(JsonNode payload) {
    var prepared = new LinkedHashMap<UUID, UUID>();
    var revisions = new LinkedHashMap<UUID, Integer>();
    boolean unique = true;
    for (var item : list(payload, "prepared_results")) {
      unique &= prepared.put(id(item, "project_source_id"), id(item, "prepared_job_id")) == null;
    }
    for (var item : list(payload, "connector_revisions")) {
      unique &=
          revisions.put(id(item, "project_source_id"), number(item, "connector_revision")) == null;
    }
    return new DatasetWriter.Replacement(sources(payload), prepared, revisions, unique);
  }

  private static JsonNode list(JsonNode payload, String name) {
    return array(member(payload, name, PAYLOAD, false), PAYLOAD + "." + name);
  }

  private static int number(JsonNode parent, String name) {
    var value = member(parent, name, PAYLOAD, false);
    positiveInt(value, PAYLOAD + "." + name);
    return value.intValue();
  }

  private static UUID id(JsonNode parent, String name) {
    var value = member(parent, name, PAYLOAD, false);
    uuid(value, PAYLOAD + "." + name, false);
    return UUID.fromString(value.stringValue());
  }

  private static Set<UUID> ids(JsonNode payload, String name) {
    var result = new LinkedHashSet<UUID>();
    for (var value : array(member(payload, name, PAYLOAD, false), PAYLOAD + "." + name)) {
      uuid(value, PAYLOAD + "." + name + "[]", false);
      result.add(UUID.fromString(value.stringValue()));
    }
    return result;
  }

  private static String json(Set<UUID> ids) {
    return JsonMapper.shared().writeValueAsString(ids);
  }
}
