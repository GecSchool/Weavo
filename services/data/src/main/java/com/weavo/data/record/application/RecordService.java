package com.weavo.data.record.application;

import com.weavo.data.record.infrastructure.RecordQuery;
import com.weavo.data.record.infrastructure.SourceMappingClient;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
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

  public static final class UnknownField extends RuntimeException {}

  public static final class RecordNotFound extends RuntimeException {}

  /** 공개 버전에 필드 정의가 없으면 빈 레코드로 바꾸지 않는다. */
  public static final class SchemaUnavailable extends RuntimeException {}

  private final RecordQuery records;
  private final SourceMappingClient sources;

  public RecordService(RecordQuery records, SourceMappingClient sources) {
    this.records = records;
    this.sources = sources;
  }

  /** fields가 null이면 모든 사용자 필드를 반환한다. 시스템 필드는 항상 포함한다. */
  public Map<String, Object> find(
      UUID projectId, int schemaVersion, long recordId, List<String> fields) {
    var snapshot = records.find(projectId, recordId).orElseThrow(VersionNotFound::new);
    int active = snapshot.activeVersion();
    if (schemaVersion < 1 || schemaVersion > active) throw new VersionNotFound();
    if (schemaVersion < active) throw new VersionGone(active);
    var values = snapshot.values();
    if (values.isEmpty()) throw new SchemaUnavailable();
    if (fields != null && !values.keySet().containsAll(fields)) throw new UnknownField();
    var found = snapshot.record().orElseThrow(RecordNotFound::new);

    // DB 조회가 끝난 뒤 호출해 외부 응답을 기다리는 동안 연결을 점유하지 않는다.
    var sourceIds = sources.resolve(Set.of(found.projectSourceId()));
    var data = new LinkedHashMap<String, Object>();
    data.put("record_id", found.id());
    data.put("source_id", sourceIds.get(found.projectSourceId()));
    data.put("source_url", found.sourceUrl());
    data.put("collected_at", found.collectedAt());
    // 저장한 JSON을 그대로 내보내 큰 수의 정밀도를 유지한다.
    for (var name : fields == null ? values.keySet() : fields) {
      var value = values.get(name);
      data.put(name, value == null ? null : new RawValue(value));
    }
    return data;
  }
}
