package com.weavo.control.analysis.api;

import com.weavo.control.analysis.application.CandidateEditing;
import com.weavo.control.analysis.application.RevisionCandidates;
import com.weavo.control.project.application.ProjectService;
import com.weavo.http.ApiError;
import com.weavo.siteaccess.SiteAccess;
import com.weavo.siteaccess.SiteAccessException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.*;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/control/v1/projects/{p}")
public class SourceChangeController {
  private final ProjectService projects;
  private final RevisionCandidates revisions;
  private final CandidateEditing edits;

  public SourceChangeController(
      ProjectService projects, RevisionCandidates revisions, CandidateEditing edits) {
    this.projects = projects;
    this.revisions = revisions;
    this.edits = edits;
  }

  @GetMapping("/schema")
  public ResponseEntity<?> schema(@PathVariable UUID p, @AuthenticationPrincipal Jwt user) {
    if (projects.find(p, UUID.fromString(user.getSubject())).isEmpty())
      return ResponseEntity.notFound().build();
    tools.jackson.databind.JsonNode row;
    try {
      row = revisions.published(p);
    } catch (
        com.weavo.control.collection.infrastructure.CollectionInputs.NoPublishedSchema pending) {
      return ResponseEntity.status(404)
          .body(ApiError.of("SCHEMA_NOT_FOUND", "공개된 스키마가 없습니다.", false));
    }
    return ResponseEntity.ok(
        Map.of("schema_version", row.get("schema_version"), "fields", row.at("/schema/fields")));
  }

  record Addition(
      @NotNull UUID analysisId, @Min(1) int expectedRevision, @NotBlank String listUrl) {}

  @PostMapping("/sources")
  public ResponseEntity<?> addSource(
      @PathVariable UUID p, @Valid @RequestBody Addition body, @AuthenticationPrincipal Jwt user) {
    try {
      SiteAccess.normalizeAddress(body.listUrl());
      return ResponseEntity.status(201)
          .body(
              edits.add(
                  UUID.fromString(user.getSubject()),
                  p,
                  body.analysisId(),
                  body.expectedRevision(),
                  body.listUrl()));
    } catch (SiteAccessException invalid) {
      return ResponseEntity.badRequest()
          .body(ApiError.of("INVALID_REQUEST", "공개 HTTP(S) URL을 입력해 주세요.", false));
    }
  }

  @DeleteMapping("/sources/{s}")
  public ResponseEntity<?> removeSource(
      @PathVariable UUID p,
      @PathVariable UUID s,
      @RequestParam("analysis_id") UUID analysis,
      @RequestParam("expected_revision") @Min(1) int revision,
      @AuthenticationPrincipal Jwt user) {
    return ResponseEntity.ok(
        edits.markRemoval(UUID.fromString(user.getSubject()), p, analysis, revision, s));
  }

  @ExceptionHandler(CandidateEditing.Unavailable.class)
  ResponseEntity<?> unavailable() {
    return ResponseEntity.notFound().build();
  }

  @ExceptionHandler(CandidateEditing.Conflict.class)
  ResponseEntity<?> conflict(CandidateEditing.Conflict error) {
    return ResponseEntity.status(409)
        .body(Map.of("code", "REVISION_CONFLICT", "current_revision", error.revision));
  }
}
