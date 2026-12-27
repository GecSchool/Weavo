package com.weavo.data.record.domain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class FieldFilterTest {
  @ParameterizedTest
  @ValueSource(strings = {"string", "number", "date", "datetime", "boolean", "url", "uuid"})
  void supportsEqualityAndActualNullForEveryKnownType(String type) {
    assertTrue(FieldFilter.supports(type, "eq"));
    assertTrue(FieldFilter.supports(type, "is_null"));
    assertEquals(type.equals("string"), FieldFilter.supports(type, "contains"));
    boolean ordered = type.equals("number") || type.equals("date") || type.equals("datetime");
    for (String op : new String[] {"gt", "gte", "lt", "lte"}) {
      assertEquals(ordered, FieldFilter.supports(type, op));
    }
  }

  @Test
  void rejectsUnknownTypesAndOperators() {
    assertFalse(FieldFilter.supports("object", "eq"));
    assertFalse(FieldFilter.supports("string", "or"));
    assertFalse(FieldFilter.supports(null, "eq"));
    assertFalse(FieldFilter.supports("number", null));
  }
}
