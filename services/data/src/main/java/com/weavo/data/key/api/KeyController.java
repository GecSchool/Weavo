package com.weavo.data.key.api;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.weavo.data.key.application.KeyService;
import com.weavo.http.ApiError;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.TransactionException;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/projects/{p}/keys")
public class KeyController {
  private final KeyService keys;

  public KeyController(KeyService keys) {
    this.keys = keys;
  }

  @GetMapping
  KeyList list(@PathVariable("p") UUID projectId) {
    return new KeyList(
        keys.list(projectId).stream()
            .map(key -> new KeyItem(key.id(), key.name(), key.lastUsedAt()))
            .toList());
  }

  @PostMapping
  @ResponseStatus(HttpStatus.CREATED)
  IssueResponse issue(@PathVariable("p") UUID projectId, @Valid @RequestBody IssueRequest request) {
    var issued = keys.issue(projectId, request.name());
    return new IssueResponse(issued.id(), issued.secret());
  }

  @DeleteMapping("/{k}")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  void revoke(@PathVariable("p") UUID projectId, @PathVariable("k") UUID keyId) {
    keys.revoke(projectId, keyId);
  }

  // PostgreSQL text에는 NUL 문자를 저장할 수 없다.
  record IssueRequest(@NotBlank @Pattern(regexp = "[^\\x00]*") String name) {}

  record IssueResponse(@JsonProperty("key_id") UUID keyId, String secret) {
    @Override
    public String toString() {
      return "IssueResponse[keyId=" + keyId + ", secret=redacted]";
    }
  }

  record KeyList(List<KeyItem> keys) {}

  record KeyItem(
      @JsonProperty("key_id") UUID keyId,
      String name,
      @JsonProperty("last_used_at") Instant lastUsedAt) {}

  @ExceptionHandler(KeyService.ProjectDeleted.class)
  ResponseEntity<ApiError> projectDeleted() {
    return ResponseEntity.status(HttpStatus.CONFLICT)
        .body(ApiError.of("PROJECT_DELETED", "삭제된 프로젝트에는 키를 발급할 수 없습니다.", false));
  }

  @ExceptionHandler(KeyService.KeyNotFound.class)
  ResponseEntity<ApiError> keyNotFound() {
    return ResponseEntity.status(HttpStatus.NOT_FOUND)
        .body(ApiError.of("KEY_NOT_FOUND", "키를 찾을 수 없습니다.", false));
  }

  /** 발급은 저장 여부가 불확실할 수 있어 자동 재시도를 권하지 않는다. */
  @ExceptionHandler({DataAccessException.class, TransactionException.class})
  ResponseEntity<ApiError> unavailable(HttpMethod method) {
    boolean retryable = !HttpMethod.POST.equals(method);
    return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
        .body(ApiError.of("KEY_UNAVAILABLE", "키 요청의 처리 결과를 확인할 수 없습니다.", retryable));
  }
}
