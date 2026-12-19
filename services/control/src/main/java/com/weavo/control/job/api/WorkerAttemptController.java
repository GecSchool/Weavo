package com.weavo.control.job.api;

import com.weavo.control.job.application.WorkerLeases;
import com.weavo.http.ApiError;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.springframework.dao.DataAccessException;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.TransactionException;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/internal/v1/jobs/{job}")
public class WorkerAttemptController {
  private static final String ID =
      "[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}";

  record Attempt(@NotNull @Pattern(regexp = ID) String attemptId) {}

  record Renewal(Instant leaseExpiresAt) {}

  private final WorkerLeases leases;

  public WorkerAttemptController(WorkerLeases leases) {
    this.leases = leases;
  }

  @PostMapping("/attempts:claim")
  public ResponseEntity<?> claim(
      @PathVariable @Pattern(regexp = ID) String job,
      @Valid @RequestBody Attempt body,
      @RequestAttribute(WorkerAccess.KIND) String kind) {
    return ResponseEntity.ok()
        .cacheControl(CacheControl.noStore())
        .body(leases.claim(kind, UUID.fromString(job), UUID.fromString(body.attemptId())));
  }

  @PostMapping("/attempts/{attempt}:heartbeat")
  public ResponseEntity<?> heartbeat(
      @PathVariable @Pattern(regexp = ID) String job,
      @PathVariable @Pattern(regexp = ID) String attempt,
      @RequestBody Map<String, Object> body,
      @RequestAttribute(WorkerAccess.KIND) String kind) {
    var expiry = leases.heartbeat(kind, UUID.fromString(job), UUID.fromString(attempt));
    if (expiry == null)
      return ResponseEntity.status(409)
          .body(ApiError.of("LEASE_LOST", "시도 소유권을 확인할 수 없습니다.", false));
    return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(new Renewal(expiry));
  }

  @ExceptionHandler(java.util.NoSuchElementException.class)
  ResponseEntity<?> notFound() {
    return ResponseEntity.status(404).body(ApiError.of("JOB_NOT_FOUND", "작업을 찾을 수 없습니다.", false));
  }

  @ExceptionHandler({DataAccessException.class, TransactionException.class})
  ResponseEntity<?> unavailable() {
    return ResponseEntity.status(503)
        .body(ApiError.of("LEDGER_UNAVAILABLE", "작업 원장을 확인할 수 없습니다.", true));
  }
}
