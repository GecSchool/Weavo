import {
  array,
  choice,
  integer,
  invalid,
  nullable,
  object,
  string,
} from "./analysisResponseValues";
import { parseCandidate } from "./candidateResponse";
import { parseSource } from "./analysisSampleResponse";
import {
  parseApprovalBlock,
  parseRemovalPreview,
  parseRuleChanges,
} from "./analysisChangeResponse";
import type { AnalysisSnapshot } from "../types/analysis";

export function parseAnalysis(value: unknown): AnalysisSnapshot {
  const data = object(value);
  const sampleCount = nullable(
    data.recommendation_sample_count ?? null,
    integer,
  );
  if (sampleCount !== null && sampleCount > 50) throw invalid();
  return {
    analysis_id: string(data.analysis_id),
    mode:
      data.mode === undefined
        ? undefined
        : choice(data.mode, [
            "initial",
            "schema_revision",
            "source_attachment",
          ] as const),
    rule_changes:
      data.rule_changes === undefined
        ? undefined
        : parseRuleChanges(data.rule_changes),
    approval_block:
      data.approval_block === undefined
        ? undefined
        : nullable(data.approval_block, parseApprovalBlock),
    recommendation_sample_count: sampleCount,
    status: choice(data.status, ["RUNNING", "READY", "FAILED", "CANCELLED"]),
    candidate_revision: integer(data.candidate_revision),
    validation_status: nullable(data.validation_status, string),
    candidate: nullable(data.candidate, parseCandidate),
    sources: array(data.sources, parseSource),
    source_removal_preview:
      data.source_removal_preview === undefined
        ? undefined
        : nullable(data.source_removal_preview, parseRemovalPreview),
  };
}
