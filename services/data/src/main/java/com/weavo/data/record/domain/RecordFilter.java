package com.weavo.data.record.domain;

import java.math.BigDecimal;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;
import java.util.regex.Pattern;

/** 필드 타입에 맞게 변환한 필터 조건. 값은 저장된 표현과 바로 비교할 수 있다. */
public record RecordFilter(RecordField field, String operator, Object value) {
  private static final Pattern DATE = Pattern.compile("[0-9]{4}-[0-9]{2}-[0-9]{2}");
  // PostgreSQL numeric이 표현할 수 있는 자릿수
  private static final int MAX_INTEGER_DIGITS = 131_072;
  private static final int MAX_SCALE = 16_383;

  /** 연산자나 값이 필드 타입에 맞지 않으면 IllegalArgumentException이다. */
  public static RecordFilter of(RecordField field, String operator, String raw) {
    if (!FieldFilter.supports(field.type(), operator))
      throw new IllegalArgumentException("Unsupported operator");
    // PostgreSQL text에는 NUL 문자가 없다.
    if (raw.indexOf('\0') >= 0) throw new IllegalArgumentException("NUL character");
    try {
      return new RecordFilter(field, operator, convert(field, operator, raw));
    } catch (ArithmeticException | DateTimeException invalid) {
      throw new IllegalArgumentException("Invalid value", invalid);
    }
  }

  private static Object convert(RecordField field, String operator, String raw) {
    if (operator.equals("is_null")) return toBoolean(raw);
    return switch (field.type()) {
      case "number" -> field.system() ? new BigDecimal(raw).longValueExact() : toNumber(raw);
      case "boolean" -> Boolean.toString(toBoolean(raw));
      case "date" -> toDate(raw);
      case "uuid" -> toUuid(raw);
      case "datetime" -> toUtc(raw, field.system());
      default -> raw;
    };
  }

  private static boolean toBoolean(String raw) {
    return switch (raw) {
      case "true" -> true;
      case "false" -> false;
      default -> throw new IllegalArgumentException("Expected true or false");
    };
  }

  private static UUID toUuid(String raw) {
    var id = UUID.fromString(raw);
    // fromString은 자릿수가 모자란 값도 받는다.
    if (!id.toString().equalsIgnoreCase(raw)) throw new IllegalArgumentException("Expected UUID");
    return id;
  }

  private static BigDecimal toNumber(String raw) {
    var number = new BigDecimal(raw);
    if (Math.abs((long) number.scale()) > MAX_SCALE
        || (long) number.precision() - number.scale() > MAX_INTEGER_DIGITS)
      throw new IllegalArgumentException("Number is out of range");
    return number;
  }

  private static String toDate(String raw) {
    if (!DATE.matcher(raw).matches()) throw new IllegalArgumentException("Expected YYYY-MM-DD");
    return LocalDate.parse(raw).toString();
  }

  private static Object toUtc(String raw, boolean system) {
    var utc = OffsetDateTime.parse(raw).withOffsetSameInstant(ZoneOffset.UTC);
    if (utc.getYear() < 0 || utc.getYear() > 9999)
      throw new IllegalArgumentException("Year is out of range");
    return system ? utc : utc.toInstant().toString();
  }
}
