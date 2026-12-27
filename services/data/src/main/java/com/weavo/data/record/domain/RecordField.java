package com.weavo.data.record.domain;

import java.util.List;
import java.util.UUID;

/** 필터와 정렬에 쓸 수 있는 필드. 시스템 필드는 id가 없다. */
public record RecordField(String name, String type, UUID id) {
  public static final List<RecordField> SYSTEM =
      List.of(
          new RecordField("record_id", "number", null),
          new RecordField("collected_at", "datetime", null),
          new RecordField("source_id", "uuid", null),
          new RecordField("source_url", "url", null));

  public boolean system() {
    return id == null;
  }
}
