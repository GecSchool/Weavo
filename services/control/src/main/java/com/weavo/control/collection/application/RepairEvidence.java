package com.weavo.control.collection.application;

import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import tools.jackson.databind.JsonNode;

/** 워커가 보고한 식별자와 단계만 남긴다. 오류 메시지와 원문 참조는 복사하지 않는다. */
record RepairEvidence(String scope, String stage, Set<String> fields) {
  private static final Set<String> FIELD_CODES =
      Set.of("FIELD_EXTRACTION_FAILED", "TYPE_CONVERSION_FAILED", "PARSER_FAILED");
  private static final Set<String> STAGES =
      Set.of(
          "LIST_ACCESS",
          "LIST_NAVIGATION",
          "LIST_EXTRACTION",
          "DETAIL_NAVIGATION",
          "DETAIL_RETURN",
          "CRAWLER_EXTRACTION",
          "TEMPORARY_EXTRACTION",
          "FINAL_EXTRACTION",
          "FIELD_VALIDATION");

  static boolean fieldFailure(String code) {
    return FIELD_CODES.contains(code);
  }

  static boolean supports(String code) {
    return fieldFailure(code) || "NAVIGATION_FAILED".equals(code);
  }

  static RepairEvidence from(UUID link, JsonNode error, JsonNode notice) {
    var code = error.path("code").asString("");
    if (!supports(code)) return null;
    String stage = error.path("stage").asString("");
    var fields = new TreeSet<String>();
    if (notice != null) {
      // IssueObservations에서 시도·참여 대상·스키마 필드와 범위를 이미 대조했다.
      for (var id : notice.get("field_ids")) fields.add(id.stringValue());
      return new RepairEvidence(
          notice.get("scope").stringValue(), STAGES.contains(stage) ? stage : null, fields);
    }

    var details = error.path("details");
    if (details.has("field_ids")) {
      if (!details.get("field_ids").isArray()) return null;
      for (var id : details.get("field_ids")) fields.add(id.asString(""));
    }
    if (details.has("field_id")) fields.add(details.get("field_id").asString(""));
    for (var item : error.path("failure_evidence")) {
      if (!link.toString().equals(item.path("project_source_id").asString(""))) return null;
      fields.add(item.path("field_id").asString(""));
    }
    // 상세 화면 접근 오류도 NAVIGATION_FAILED다. 필드 근거가 있으면 해당 연결에 한정한다.
    String scope = "PROJECT_SOURCE";
    if (!fieldFailure(code) && fields.isEmpty()) {
      boolean changedList =
          "DETAIL_NAVIGATION".equals(stage)
              && "LIST_CHANGED".equals(details.path("reason").asString(""));
      if (!changedList
          && !Set.of("LIST_ACCESS", "LIST_NAVIGATION", "LIST_EXTRACTION", "DETAIL_RETURN")
              .contains(stage)) return null;
      scope = "SOURCE";
    }
    return new RepairEvidence(scope, STAGES.contains(stage) ? stage : null, fields);
  }
}
