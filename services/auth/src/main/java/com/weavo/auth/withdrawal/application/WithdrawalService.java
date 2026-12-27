package com.weavo.auth.withdrawal.application;

import com.weavo.auth.account.application.AccountStatusService;
import com.weavo.auth.withdrawal.infrastructure.CleanupRepository;
import com.weavo.auth.withdrawal.infrastructure.ControlCleanupClient;
import com.weavo.auth.withdrawal.infrastructure.ControlCleanupClient.Rejected;
import com.weavo.auth.withdrawal.infrastructure.ControlCleanupClient.Unavailable;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class WithdrawalService {
  private final AccountStatusService accounts;
  private final CleanupRepository cleanup;
  private final ControlCleanupClient control;
  private final TransactionTemplate transactions;

  public WithdrawalService(
      AccountStatusService accounts,
      CleanupRepository cleanup,
      ControlCleanupClient control,
      TransactionTemplate transactions) {
    this.accounts = accounts;
    this.cleanup = cleanup;
    this.control = control;
    this.transactions = transactions;
  }

  public UUID start(UUID owner) {
    control.requireConfigured();
    UUID accepted =
        transactions.execute(tx -> {
          if (accounts.beginWithdrawal(owner)) {
            cleanup.start(owner);
            return null;
          }
          var previous = cleanup.lock(owner).orElseThrow(Unavailable::new);
          if ("FAILED".equals(previous.status())) throw new Unavailable();
          if (previous.jobId() != null) return previous.jobId();
          cleanup.retry(owner);
          return null;
        });
    return accepted != null ? accepted : dispatch(owner);
  }

  public void retryDue(UUID owner) {
    control.requireConfigured();
    if (cleanup.claimDue(owner)) dispatch(owner);
  }

  private UUID dispatch(UUID owner) {
    UUID job;
    try {
      // 차단과 접수 기록이 커밋된 뒤에만 Control을 호출한다.
      job = control.request(owner);
    } catch (Rejected rejected) {
      boolean restored =
          Boolean.TRUE.equals(
              transactions.execute(tx -> {
                // 다른 시도에서 이미 접수했을 가능성이 있으면 차단을 유지한다.
                if (!accounts.lockWithdrawing(owner) || !cleanup.cancelFirstAttempt(owner))
                  return false;
                accounts.restoreAfterRejection(owner);
                return true;
              }));
      if (!restored) throw new Unavailable();
      throw rejected;
    }
    return transactions.execute(tx -> {
      var current = cleanup.lock(owner).orElseThrow(Unavailable::new);
      if (current.jobId() == null) cleanup.accept(owner, job);
      else if (!job.equals(current.jobId()) || "FAILED".equals(current.status()))
        throw new Unavailable();
      return job;
    });
  }

  @Transactional
  public void complete(UUID owner, UUID job, String failureCode) {
    // 계정, 원장 순서로 잠근다. 삭제 후 재전달은 남아 있는 원장에서 확인한다.
    boolean withdrawing = accounts.lockWithdrawing(owner);
    var current = cleanup.lock(owner).orElseThrow(Conflict::new);
    if (current.jobId() == null) throw new Unavailable();
    if (!job.equals(current.jobId())) throw new Conflict();
    if ("SUCCEEDED".equals(current.status())) return;
    if (!withdrawing) throw new Conflict();
    if (failureCode == null) cleanup.erase(owner);
    else if (!"FAILED".equals(current.status())) cleanup.failed(owner, failureCode);
  }

  public static final class Conflict extends RuntimeException {}
}
