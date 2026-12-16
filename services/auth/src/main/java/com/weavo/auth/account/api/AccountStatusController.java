package com.weavo.auth.account.api;

import com.weavo.auth.account.application.AccountStatusService;
import com.weavo.http.ApiError;
import java.util.Map;
import java.util.UUID;
import org.springframework.dao.DataAccessException;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.TransactionException;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class AccountStatusController {
  private final AccountStatusService accounts;

  public AccountStatusController(AccountStatusService accounts) {
    this.accounts = accounts;
  }

  @GetMapping("/internal/v1/accounts/{userId}/access-status")
  public ResponseEntity<?> status(@PathVariable("userId") UUID userId) {
    try {
      return ResponseEntity.ok(Map.of("user_id", userId, "access_status", accounts.lookup(userId)));
    } catch (DataAccessException | TransactionException unavailable) {
      return ResponseEntity.status(503)
          .body(ApiError.of("ACCOUNT_UNAVAILABLE", "계정 상태를 확인할 수 없습니다.", true));
    }
  }
}
