package com.weavo.data.record.domain;

import java.util.Set;

/** 필드 타입별로 허용하는 연산자. uuid는 시스템 필드에만 쓴다. */
public final class FieldFilter {
  private static final Set<String> EXACT = Set.of("eq", "is_null");
  private static final Set<String> TEXT = Set.of("eq", "contains", "is_null");
  private static final Set<String> ORDERED = Set.of("eq", "gt", "gte", "lt", "lte", "is_null");

  private FieldFilter() {}

  public static boolean supports(String fieldType, String operator) {
    if (fieldType == null || operator == null) return false;
    return switch (fieldType) {
      case "string" -> TEXT.contains(operator);
      case "number", "date", "datetime" -> ORDERED.contains(operator);
      case "boolean", "url", "uuid" -> EXACT.contains(operator);
      default -> false;
    };
  }
}
