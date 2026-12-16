package com.weavo.http;

import java.util.UUID;

public final class AccountAccessKey {
  private AccountAccessKey() {}

  public static String forUser(UUID userId) {
    return "weavo:auth:access:v1:" + userId;
  }
}
