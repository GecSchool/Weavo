package com.weavo.data.record.domain;

import java.util.Set;

/** 활성 스키마의 사용자 필드에만 적용한다. 시스템 필드와 값 변환은 별도로 검증한다. */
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
      case "boolean", "url" -> EXACT.contains(operator);
      default -> false;
    };
  }
}
