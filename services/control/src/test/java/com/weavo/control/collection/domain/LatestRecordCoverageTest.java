package com.weavo.control.collection.domain;

import static org.junit.jupiter.api.Assertions.assertThrows;

import com.weavo.control.collection.domain.LatestRecordCoverage.Target;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class LatestRecordCoverageTest {
  private final UUID source = UUID.randomUUID();
  private final Target first = new Target(UUID.randomUUID(), UUID.randomUUID());
  private final Target second = new Target(UUID.randomUUID(), UUID.randomUUID());
  private final List<Target> requested = List.of(first, second);

  @Test
  void acceptsAllTargetsRegardlessOfResponseOrder() {
    LatestRecordCoverage.verify(source, requested, source, List.of(second, first));
  }

  @Test
  void rejectsMissingRepeatedOrMisassignedTargets() {
    var mismatched = new Target(second.projectId(), first.projectSourceId());
    for (var response :
        List.of(List.of(first), List.of(first, first), List.of(first, mismatched))) {
      assertThrows(
          IllegalArgumentException.class,
          () -> LatestRecordCoverage.verify(source, requested, source, response));
    }
  }

  @Test
  void rejectsEmptyOrRepeatedRequestTargets() {
    assertThrows(
        IllegalArgumentException.class,
        () -> LatestRecordCoverage.verify(source, List.of(), source, List.of()));
    assertThrows(
        IllegalArgumentException.class,
        () -> LatestRecordCoverage.verify(source, List.of(first, first), source, List.of(first)));
  }

  @Test
  void rejectsAResponseForAnotherSharedSource() {
    assertThrows(
        IllegalArgumentException.class,
        () -> LatestRecordCoverage.verify(source, requested, UUID.randomUUID(), requested));
  }
}
