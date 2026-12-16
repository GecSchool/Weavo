package com.weavo.control.collection.domain;

import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/** 최신값 조회의 대상 누락과 정상 0건을 구분한다. 값·버전은 별도로 검증한다. */
public final class LatestRecordCoverage {
  private LatestRecordCoverage() {}

  public record Target(UUID projectId, UUID projectSourceId) {
    public Target {
      Objects.requireNonNull(projectId);
      Objects.requireNonNull(projectSourceId);
    }
  }

  public static void verify(
      UUID sourceId, List<Target> requested, UUID returnedSourceId, List<Target> returned) {
    if (!Objects.requireNonNull(sourceId).equals(returnedSourceId) || requested.isEmpty()) {
      throw new IllegalArgumentException("Invalid latest records source or request");
    }
    var missing = new HashSet<>(requested);
    if (missing.size() != requested.size() || missing.contains(null)) {
      throw new IllegalArgumentException("Invalid latest records targets");
    }
    for (Target target : returned) {
      if (!missing.remove(target)) {
        throw new IllegalArgumentException("Unexpected or repeated target");
      }
    }
    if (!missing.isEmpty()) {
      throw new IllegalArgumentException("Incomplete latest records response");
    }
  }
}
