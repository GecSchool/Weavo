package com.weavo.control.analysis.api;

import com.weavo.control.analysis.application.CandidateApproval;
import com.weavo.control.analysis.application.CandidateEditing;
import com.weavo.http.ApiError;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import java.util.*;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.JsonNode;

@RestController
@RequestMapping("/control/v1/projects/{p}/analyses/{a}")
public class CandidateEditingController {
  private final CandidateEditing edits;

  private final CandidateApproval approvals;

  public CandidateEditingController(CandidateEditing edits, CandidateApproval approvals) {
    this.approvals = approvals;
    this.edits = edits;
  }

  @PostMapping("/sources/{s}/retry")
  public ResponseEntity<?> retry(
      @PathVariable UUID p,
      @PathVariable UUID a,
      @PathVariable UUID s,
      @AuthenticationPrincipal Jwt user) {
    return ResponseEntity.accepted()
        .body(Map.of("job_id", edits.retry(UUID.fromString(user.getSubject()), p, a, s)));
  }

  @PatchMapping("/candidate")
  public ResponseEntity<?> patch(
      @PathVariable UUID p,
      @PathVariable UUID a,
      @RequestBody JsonNode body,
      @AuthenticationPrincipal Jwt user) {
    try {
      var edited = edits.patch(UUID.fromString(user.getSubject()), p, a, body);
      return ResponseEntity.status(edited.validationStatus().equals("PENDING") ? 202 : 200)
          .body(edited);
    } catch (CandidateEditing.Conflict conflict) {
      return ResponseEntity.status(409)
          .body(Map.of("code", "REVISION_CONFLICT", "current_revision", conflict.revision));
    } catch (IllegalArgumentException invalid) {
      return ResponseEntity.unprocessableContent()
          .body(
              Map.of(
                  "code",
                  "INVALID_CANDIDATE",
                  "errors",
                  List.of(Map.of("path", invalid.getMessage(), "message", "후보 설정을 확인하세요."))));
    } catch (org.springframework.dao.DataAccessResourceFailureException
        | org.springframework.transaction.CannotCreateTransactionException failure) {
      return ResponseEntity.status(503)
          .body(ApiError.of("STORE_UNAVAILABLE", "후보 저장소에 연결할 수 없습니다.", true));
    }
  }

  record Approve(@Min(1) int candidateRevision) {}

  @PostMapping("/approve")
  public ResponseEntity<?> approve(
      @PathVariable UUID p,
      @PathVariable UUID a,
      @Valid @RequestBody Approve request,
      @AuthenticationPrincipal Jwt user) {
    try {
      var job =
          approvals.approve(UUID.fromString(user.getSubject()), p, a, request.candidateRevision());
      return ResponseEntity.accepted().body(Map.of("job_id", job));
    } catch (CandidateApproval.PreviousChangePending pending) {
      return ResponseEntity.status(409)
          .body(ApiError.of("PREVIOUS_CHANGE_PENDING", "이전 변경의 종료 확인을 기다리고 있습니다.", true));
    } catch (CandidateApproval.RemovalPreviewUnavailable unavailable) {
      return ResponseEntity.status(503)
          .body(ApiError.of("SOURCE_REMOVAL_PREVIEW_UNAVAILABLE", "삭제 영향 조회를 다시 시도해 주세요.", true));
    } catch (CandidateApproval.ValidationIncomplete invalid) {
      return ResponseEntity.unprocessableContent()
          .body(ApiError.of("VALIDATION_INCOMPLETE", "포함된 모든 출처의 현재 검증 결과가 필요합니다.", false));
    }
  }

  record Cancel(@Min(1) int expectedRevision) {}

  @PostMapping("/cancel")
  public ResponseEntity<?> cancel(
      @PathVariable UUID p,
      @PathVariable UUID a,
      @Valid @RequestBody Cancel body,
      @AuthenticationPrincipal Jwt user) {
    edits.cancel(UUID.fromString(user.getSubject()), p, a, body.expectedRevision());
    return ResponseEntity.noContent().build();
  }

  @ExceptionHandler(CandidateEditing.Unavailable.class)
  ResponseEntity<?> missing() {
    return ResponseEntity.status(404).body(ApiError.of("NOT_FOUND", "대상을 찾을 수 없습니다.", false));
  }

  @ExceptionHandler(CandidateEditing.Conflict.class)
  ResponseEntity<?> conflict(CandidateEditing.Conflict conflict) {
    return ResponseEntity.status(409)
        .body(
            new ApiError(
                new ApiError.Detail(
                    "REVISION_CONFLICT",
                    "현재 후보를 다시 확인하세요.",
                    Map.of("current_revision", conflict.revision),
                    false)));
  }
}
