package com.weavo.auth.withdrawal.application;

import com.weavo.auth.withdrawal.infrastructure.CleanupRepository;
import com.weavo.auth.withdrawal.infrastructure.ControlCleanupClient.Unavailable;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.dao.DataAccessException;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.TransactionException;

@Component
@EnableScheduling
@Profile("!test")
class WithdrawalRecovery {
  private static final Logger log = LoggerFactory.getLogger(WithdrawalRecovery.class);
  private final CleanupRepository cleanup;
  private final WithdrawalService service;

  WithdrawalRecovery(CleanupRepository cleanup, WithdrawalService service) {
    this.cleanup = cleanup;
    this.service = service;
  }

  @Scheduled(fixedDelay = 30000, initialDelay = 30000)
  void recover() {
    for (UUID owner : cleanup.due()) {
      try {
        service.retryDue(owner);
      } catch (Unavailable | DataAccessException | TransactionException unavailable) {
        log.warn("계정 정리 접수 확인에 실패했습니다. 다음 주기에 재시도합니다.");
      }
    }
  }
}
