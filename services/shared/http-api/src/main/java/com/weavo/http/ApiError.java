package com.weavo.http;

import java.util.Map;

public record ApiError(Detail error) {
  public record Detail(
      String code, String message, Map<String, Object> details, boolean retryable) {}

  public static ApiError of(String code, String message, boolean retryable) {
    return new ApiError(new Detail(code, message, Map.of(), retryable));
  }
}
