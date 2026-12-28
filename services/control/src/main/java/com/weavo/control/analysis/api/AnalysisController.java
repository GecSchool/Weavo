package com.weavo.control.analysis.api;

import com.weavo.control.analysis.application.InitialAnalysisService;
import com.weavo.control.analysis.application.RevisionCandidates;
import com.weavo.http.ApiError;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

@RestController
public class AnalysisController {
  private static final String ID =
      "[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}";

  record Request(
      @NotNull @Pattern(regexp = "initial|schema_revision|source_attachment") String mode,
      @NotNull List<@NotNull @Pattern(regexp = ID) String> projectSourceIds,
      @Pattern(regexp = ID) String reviewJobId) {}

  private final InitialAnalysisService analyses;

  private final RevisionCandidates revisions;

  public AnalysisController(InitialAnalysisService analyses, RevisionCandidates revisions) {
    this.revisions = revisions;
    this.analyses = analyses;
  }

  @ExceptionHandler(
      com.weavo.control.collection.infrastructure.CollectionInputs.NoPublishedSchema.class)
  ResponseEntity<?> noPublishedSchema() {
    return ResponseEntity.status(409)
        .body(ApiError.of("INVALID_PROJECT_STATE", "공개된 스키마가 없습니다.", false));
  }

  @PostMapping("/control/v1/projects/{p}/analyses")
  public ResponseEntity<?> start(
      @PathVariable("p") @Pattern(regexp = ID) String project,
      @Valid @RequestBody Request request,
      @AuthenticationPrincipal Jwt principal) {
    if (request.reviewJobId() != null && !request.mode().equals("schema_revision"))
      return ResponseEntity.badRequest()
          .body(ApiError.of("INVALID_REQUEST", "검토 작업은 리비전 분석에서만 지정할 수 있습니다.", false));
    if (request.projectSourceIds().isEmpty() && !request.mode().equals("source_attachment"))
      return ResponseEntity.badRequest()
          .body(ApiError.of("INVALID_REQUEST", "분석할 출처를 선택해 주세요.", false));
    var ids = request.projectSourceIds().stream().map(UUID::fromString).collect(Collectors.toSet());
    var owner = UUID.fromString(principal.getSubject());
    var id = UUID.fromString(project);
    return switch (request.mode().equals("initial")
        ? analyses.start(owner, id, ids)
        : request.mode().equals("source_attachment")
            ? revisions.attach(owner, id, ids)
            : revisions.start(
                owner,
                id,
                ids,
                request.reviewJobId() == null ? null : UUID.fromString(request.reviewJobId()))) {
      case InitialAnalysisService.Accepted accepted -> ResponseEntity.accepted().body(accepted);
      case InitialAnalysisService.InProgress current ->
          ResponseEntity.status(409)
              .body(
                  new ApiError(
                      new ApiError.Detail(
                          "ANALYSIS_IN_PROGRESS",
                          "다른 출처 집합의 분석이 진행 중입니다.",
                          Map.of("analysis_id", current.analysisId(), "job_id", current.jobId()),
                          false)));
      case InitialAnalysisService.Rejection reason ->
          switch (reason) {
            case PROJECT_NOT_FOUND ->
                ResponseEntity.status(404)
                    .body(ApiError.of("PROJECT_NOT_FOUND", "프로젝트를 찾을 수 없습니다.", false));
            case INVALID_SOURCES ->
                ResponseEntity.badRequest()
                    .body(ApiError.of("INVALID_REQUEST", "프로젝트의 분석 가능한 출처를 확인해 주세요.", false));
            case INVALID_STATE ->
                ResponseEntity.status(409)
                    .body(ApiError.of("INVALID_PROJECT_STATE", "분석을 시작할 수 없는 상태입니다.", false));
          };
    };
  }
}
