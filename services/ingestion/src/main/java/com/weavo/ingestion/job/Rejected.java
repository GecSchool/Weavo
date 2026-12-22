package com.weavo.ingestion.job;

import java.util.Map;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** 재전달해도 달라지지 않는 업무 거절. 아무것도 쓰기 전에 던지며 실패 결과로 확정한다. */
public final class Rejected extends RuntimeException {
  private final String code;
  private final Map<String, ?> details;

  public Rejected(String code, String message, Map<String, ?> details) {
    super(message);
    this.code = code;
    this.details = details;
  }

  public Rejected(String code, String message) {
    this(code, message, Map.of());
  }

  /** 작업을 실행하고 결과에 상태와 오류를 채운다. 성공했으면 true다. */
  public static boolean capture(ObjectNode result, Runnable work) {
    try {
      work.run();
      result.put("status", "SUCCEEDED").putNull("error");
      return true;
    } catch (Rejected rejected) {
      var error =
          result
              .put("status", "FAILED")
              .putObject("error")
              .put("code", rejected.code)
              .put("message", rejected.getMessage());
      var details = error.putObject("details");
      rejected.details.forEach(
          (name, value) -> details.set(name, JsonMapper.shared().valueToTree(value)));
      return false;
    }
  }
}
