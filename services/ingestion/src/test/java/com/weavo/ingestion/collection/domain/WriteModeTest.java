package com.weavo.ingestion.collection.domain;

import static com.weavo.ingestion.collection.domain.WriteMode.APPEND;
import static com.weavo.ingestion.collection.domain.WriteMode.APPROVED_SOURCE_APPEND;
import static com.weavo.ingestion.collection.domain.WriteMode.PREPARE;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.weavo.ingestion.collection.domain.WriteMode.ChangeType;
import org.junit.jupiter.api.Test;

class WriteModeTest {
  @Test
  void distinguishesRecurringAndInitialAppend() {
    assertTrue(APPEND.requiredChange(false).isEmpty());
    assertEquals(ChangeType.INITIAL, APPEND.requiredChange(true).orElseThrow());
  }

  @Test
  void requiresSeparateChangeTypesForSourceAdditionAndRevision() {
    assertEquals(
        ChangeType.SOURCE_CHANGE, APPROVED_SOURCE_APPEND.requiredChange(true).orElseThrow());
    assertEquals(ChangeType.SCHEMA_REVISION, PREPARE.requiredChange(true).orElseThrow());
    assertThrows(
        IllegalArgumentException.class, () -> APPROVED_SOURCE_APPEND.requiredChange(false));
    assertThrows(IllegalArgumentException.class, () -> PREPARE.requiredChange(false));
  }
}
