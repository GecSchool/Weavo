package com.weavo.data.record.application;

import com.weavo.data.record.domain.RecordField;
import com.weavo.data.record.domain.RecordFilter;
import com.weavo.data.record.domain.RecordSort;
import com.weavo.data.record.infrastructure.RecordQuery;
import com.weavo.data.record.infrastructure.SourceMappingClient;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.util.RawValue;

@Service
public class RecordService {
  /** 공개 전이거나 삭제된 프로젝트, 아직 없는 버전을 구분하지 않는다. */
  public static final class VersionNotFound extends RuntimeException {}

  public static final class VersionGone extends RuntimeException {
    private final int latestVersion;

    VersionGone(int latestVersion) {
      this.latestVersion = latestVersion;
    }

    public int latestVersion() {
      return latestVersion;
    }
  }

  /** 메시지를 응답에 그대로 쓰므로 요청 값을 넣지 않는다. */
  public static final class InvalidQuery extends RuntimeException {
    InvalidQuery(String message) {
      super(message);
    }
  }

  /** 커서를 발급한 뒤 필터나 정렬 조건이 달라졌다. */
  public static final class ConditionsChanged extends RuntimeException {}

  /** 커서를 발급한 뒤 공개 데이터가 달라졌다. */
  public static final class DatasetChanged extends RuntimeException {}

  /** 조회 중이거나 커서를 발급한 뒤 프로젝트의 출처 연결이 달라졌다. */
  public static final class SourcesChanged extends RuntimeException {}

  public static final class RecordNotFound extends RuntimeException {}

  /** 공개 버전에 필드 정의가 없으면 빈 레코드로 바꾸지 않는다. */
  public static final class SchemaUnavailable extends RuntimeException {}

  public record Condition(String field, String operator, String value) {}

  /** fields가 null이면 모든 사용자 필드를 반환한다. */
  public record ListQuery(
      List<Condition> conditions,
      String sortBy,
      String sortOrder,
      List<String> fields,
      int limit,
      String cursor) {}

  public record Page(
      List<Map<String, Object>> data, int schemaVersion, long datasetRevision, String nextCursor) {}

  /** 검증을 마친 목록 조건 */
  private record Plan(
      RecordQuery.Published published,
      List<RecordField> selected,
      List<RecordFilter> filters,
      RecordSort sort,
      String conditions,
      CursorCodec.Cursor cursor) {}

  private record Selection(Plan plan, List<RecordQuery.Row> rows) {}

  private static final int MAX_LIMIT = 500;
  private static final JsonMapper JSON = JsonMapper.shared();

  private final RecordQuery records;
  private final SourceMappingClient sources;
  private final CursorCodec cursors;
  private final TransactionTemplate snapshot;

  public RecordService(
      RecordQuery records,
      SourceMappingClient sources,
      CursorCodec cursors,
      PlatformTransactionManager transactions) {
    this.records = records;
    this.sources = sources;
    this.cursors = cursors;
    snapshot = new TransactionTemplate(transactions);
    snapshot.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
    snapshot.setReadOnly(true);
  }

  public Page list(UUID projectId, int schemaVersion, ListQuery query) {
    boolean bySource =
        query.sortBy().equals("source_id")
            || query.conditions().stream().anyMatch(c -> c.field().equals("source_id"));
    SourceMappingClient.Mappings mappings = null;
    if (bySource) {
      // 버전과 입력 오류를 Control 장애보다 먼저 알린다.
      snapshot.execute(tx -> plan(projectId, schemaVersion, query));
      mappings = sources.mappings(projectId);
    }
    var current = mappings;
    var selection = snapshot.execute(tx -> select(projectId, schemaVersion, query, current));
    boolean hasMore = selection.rows().size() > query.limit();
    var rows = hasMore ? selection.rows().subList(0, query.limit()) : selection.rows();

    // 트랜잭션이 끝난 뒤 호출해 외부 응답을 기다리는 동안 연결을 점유하지 않는다.
    Map<UUID, UUID> sourceIds;
    if (bySource) {
      // 조회하는 사이 연결이 바뀌었으면 섞인 결과를 반환하지 않는다.
      if (sources.mappings(projectId).revision() != mappings.revision()) throw new SourcesChanged();
      sourceIds = mappings.sources();
    } else {
      var projectSources =
          rows.stream().map(row -> row.record().projectSourceId()).collect(Collectors.toSet());
      sourceIds = projectSources.isEmpty() ? Map.of() : sources.resolve(projectSources);
    }
    var data =
        rows.stream()
            .map(row -> data(row.record(), sourceIds, row.values().keySet(), row.values()))
            .toList();
    long datasetRevision = selection.plan().published().datasetRevision();
    var nextCursor =
        hasMore
            ? cursors.encode(
                new CursorCodec.Cursor(
                    selection.plan().conditions(),
                    datasetRevision,
                    bySource ? mappings.revision() : null,
                    rows.getLast().record().id()))
            : null;
    return new Page(data, schemaVersion, datasetRevision, nextCursor);
  }

  /** fields가 null이면 모든 사용자 필드를 반환한다. 시스템 필드는 항상 포함한다. */
  public Map<String, Object> find(
      UUID projectId, int schemaVersion, long recordId, List<String> fields) {
    var found = records.find(projectId, recordId).orElseThrow(VersionNotFound::new);
    requireActive(schemaVersion, found.activeVersion());
    var values = found.values();
    if (values.isEmpty()) throw new SchemaUnavailable();
    var names = selectedNames(fields, values.keySet());
    var record = found.record().orElseThrow(RecordNotFound::new);
    return data(record, sources.resolve(Set.of(record.projectSourceId())), names, values);
  }

  /** mappings는 source_id 조건이 없으면 null이다. */
  private Selection select(
      UUID projectId, int schemaVersion, ListQuery query, SourceMappingClient.Mappings mappings) {
    var plan = plan(projectId, schemaVersion, query);
    var cursor = plan.cursor();
    Map<UUID, UUID> sourceIds = Map.of();
    if (mappings != null) {
      if (cursor != null && !Objects.equals(cursor.mappingRevision(), mappings.revision()))
        throw new SourcesChanged();
      sourceIds = mappings.sources();
      // 출처를 모르는 공개 레코드가 있으면 조건에 맞는 결과인지 알 수 없다.
      if (!sourceIds.keySet().containsAll(records.publicSources(projectId, schemaVersion)))
        throw new SourceMappingClient.SourcesUnavailable("Public records have an unknown source");
      // 공개 레코드가 없는 프로젝트다.
      if (sourceIds.isEmpty()) return new Selection(plan, List.of());
    }
    var after = cursor == null ? null : cursor.lastRecordId();
    // 한 건을 더 읽어 다음 데이터가 있는지 확인한다.
    return new Selection(
        plan,
        records.list(
            projectId,
            schemaVersion,
            plan.selected(),
            plan.filters(),
            plan.sort(),
            sourceIds,
            after,
            query.limit() + 1));
  }

  private Plan plan(UUID projectId, int schemaVersion, ListQuery query) {
    var published = records.published(projectId).orElseThrow(VersionNotFound::new);
    requireActive(schemaVersion, published.version());
    if (published.fields().isEmpty()) throw new SchemaUnavailable();
    if (query.limit() < 1 || query.limit() > MAX_LIMIT)
      throw new InvalidQuery("limit은 1~500이어야 합니다.");

    var fields = new LinkedHashMap<String, RecordField>();
    for (var field : published.fields()) fields.put(field.name(), field);
    var selected =
        selectedNames(query.fields(), fields.keySet()).stream()
            .distinct()
            .map(fields::get)
            .toList();
    for (var field : RecordField.SYSTEM) fields.put(field.name(), field);
    var filters = new ArrayList<RecordFilter>();
    for (var condition : query.conditions()) filters.add(filter(condition, fields));
    var sortField = fields.get(query.sortBy());
    if (sortField == null || !Set.of("asc", "desc").contains(query.sortOrder()))
      throw new InvalidQuery("정렬 조건을 확인해 주세요.");
    var sort = new RecordSort(sortField, query.sortOrder().equals("asc"));

    var conditions = conditionsHash(projectId, schemaVersion, query);
    CursorCodec.Cursor cursor = null;
    if (query.cursor() != null) {
      cursor = decode(query.cursor());
      if (!cursor.conditions().equals(conditions)) throw new ConditionsChanged();
      if (cursor.datasetRevision() != published.datasetRevision()
          || !records.isPublic(projectId, schemaVersion, cursor.lastRecordId()))
        throw new DatasetChanged();
    }

    return new Plan(published, selected, filters, sort, conditions, cursor);
  }

  private CursorCodec.Cursor decode(String cursor) {
    try {
      return cursors.decode(cursor);
    } catch (IllegalArgumentException invalid) {
      throw new InvalidQuery("cursor를 확인해 주세요.");
    }
  }

  /** 필터는 모두 AND라 보낸 순서가 달라도 같은 조건이다. limit과 fields는 페이지마다 바꿀 수 있다. */
  private static String conditionsHash(UUID projectId, int schemaVersion, ListQuery query) {
    var filters =
        query.conditions().stream()
            .map(c -> List.of(c.field(), c.operator(), c.value()))
            .sorted(Comparator.comparing(JSON::writeValueAsString))
            .toList();
    var conditions = List.of(projectId, schemaVersion, query.sortBy(), query.sortOrder(), filters);
    try {
      var hash = MessageDigest.getInstance("SHA-256").digest(JSON.writeValueAsBytes(conditions));
      return Base64.getUrlEncoder().withoutPadding().encodeToString(hash);
    } catch (NoSuchAlgorithmException unsupported) {
      throw new IllegalStateException(unsupported);
    }
  }

  private static RecordFilter filter(Condition condition, Map<String, RecordField> fields) {
    var field = fields.get(condition.field());
    if (field == null) throw new InvalidQuery("필터의 필드 이름을 확인해 주세요.");
    try {
      return RecordFilter.of(field, condition.operator(), condition.value());
    } catch (IllegalArgumentException invalid) {
      throw new InvalidQuery("필터의 연산자와 값을 확인해 주세요.");
    }
  }

  private static void requireActive(int requested, int active) {
    if (requested < 1 || requested > active) throw new VersionNotFound();
    if (requested < active) throw new VersionGone(active);
  }

  private static Collection<String> selectedNames(List<String> requested, Set<String> known) {
    if (requested == null) return List.copyOf(known);
    if (!known.containsAll(requested)) throw new InvalidQuery("fields의 필드 이름을 확인해 주세요.");
    return requested;
  }

  private static Map<String, Object> data(
      RecordQuery.Found record,
      Map<UUID, UUID> sourceIds,
      Collection<String> names,
      Map<String, String> values) {
    var data = new LinkedHashMap<String, Object>();
    data.put("record_id", record.id());
    data.put("source_id", sourceIds.get(record.projectSourceId()));
    data.put("source_url", record.sourceUrl());
    data.put("collected_at", record.collectedAt());
    // 저장한 JSON을 그대로 내보내 큰 수의 정밀도를 유지한다.
    for (var name : names) {
      var value = values.get(name);
      data.put(name, value == null ? null : new RawValue(value));
    }
    return data;
  }
}
