package com.weavo.ingestion.collection.domain;

import java.util.Optional;

/** 요청에 연결된 변경의 종류만 판정한다. 실제 OPEN 가드와 버전은 쓰기 잠금 아래에서 확인한다. */
public enum WriteMode {
  APPEND,
  APPROVED_SOURCE_APPEND,
  PREPARE;

  public enum ChangeType {
    INITIAL,
    SOURCE_CHANGE,
    SCHEMA_REVISION
  }

  public Optional<ChangeType> requiredChange(boolean hasChangeJobId) {
    if (!hasChangeJobId && this != APPEND) {
      throw new IllegalArgumentException("Missing change_job_id for " + this);
    }
    if (!hasChangeJobId) return Optional.empty();
    return Optional.of(
        switch (this) {
          case APPEND -> ChangeType.INITIAL;
          case APPROVED_SOURCE_APPEND -> ChangeType.SOURCE_CHANGE;
          case PREPARE -> ChangeType.SCHEMA_REVISION;
        });
  }
}
