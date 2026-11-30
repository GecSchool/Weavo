import { now } from "../../timeline.mjs";
import { sampleValue } from "./analysis-samples.mjs";

export function snapshot(draft, scenarios, project) {
  const sampleKinds = scenarios.sampleOutcomes
    ? ["SUCCESS", "ABSENT", "FAILED"]
    : ["SUCCESS"];
  const previous =
    draft.validation === "PENDING" ? draft.revision - 1 : draft.revision;
  return {
    analysis_id: draft.id,
    mode: draft.mode,
    status: draft.status,
    candidate_revision: draft.revision,
    validation_status: draft.validation,
    recommendation_sample_count: draft.candidate
      ? draft.sourceIds.length - draft.failed.size
      : null,
    candidate: draft.candidate,
    approval_block: scenarios.approvalHold
      ? { code: "PREVIOUS_CHANGE_PENDING" }
      : null,
    source_removal_preview: draft.removals.length
      ? {
          revision: draft.revision,
          removal_only: !draft.additions.length && !draft.structural,
          sources: draft.removals.map((id) => ({
            project_source_id: id,
            status: scenarios.previewUnavailable ? "UNAVAILABLE" : "READY",
            record_count: scenarios.previewUnavailable
              ? null
              : project.records.filter((r) => r.project_source_id === id)
                  .length,
          })),
        }
      : null,
    ...(project.schema
      ? {
          rule_changes: {
            revision: draft.revision,
            entries: draft.ruleChanges,
          },
        }
      : {}),
    sources:
      draft.status === "RUNNING"
        ? []
        : draft.sourceIds.map((id) => {
            const failed = draft.failed.has(id);
            return {
              project_source_id: id,
              status: failed ? "FAILED" : "SUCCEEDED",
              validation_revision: failed ? null : previous,
              sample_revision: failed ? null : previous,
              samples: failed
                ? []
                : sampleKinds.map((kind, index) => ({
                    sample_index: index,
                    source_url: null,
                    fields: (draft.candidate?.fields ?? []).map((field) => {
                      const hasValue =
                        kind === "SUCCESS" && !scenarios.sampleOutcomes;
                      const failed = kind === "FAILED";
                      return {
                        field_id: field.field_id,
                        raw_values: hasValue
                          ? ["Public grant"]
                          : failed
                            ? ["Unparsed input"]
                            : [],
                        match_count: hasValue || failed ? 1 : 0,
                        value: hasValue
                          ? sampleValue(field, "Public grant")
                          : null,
                        status: kind,
                        error: failed
                          ? {
                              code: "EXTRACTION_FAILED",
                              message: "No value could be parsed.",
                              details: {},
                            }
                          : null,
                        failure_expires_at: failed ? now() : null,
                      };
                    }),
                  })),
              error: failed
                ? { code: "EXTRACTION_FAILED", message: "No matching element" }
                : null,
            };
          }),
  };
}
