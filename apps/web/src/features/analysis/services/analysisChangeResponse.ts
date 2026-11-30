import {
  array,
  choice,
  integer,
  invalid,
  nullable,
  object,
  string,
} from "./analysisResponseValues";
import type {
  RuleChangeSummary,
  SourceRemovalPreview,
} from "../types/analysis";

export function parseRemovalPreview(value: unknown): SourceRemovalPreview {
  const preview = object(value);
  const removalOnly = preview.removal_only;
  if (typeof removalOnly !== "boolean") throw invalid();
  const seen = new Set<string>();
  const sources = array(
    preview.sources,
    (entry): SourceRemovalPreview["sources"][number] => {
      const impact = object(entry);
      const id = string(impact.project_source_id);
      if (!id || seen.has(id)) throw invalid();
      seen.add(id);
      const status = choice(impact.status, ["READY", "UNAVAILABLE"]);
      if (status === "READY") {
        return {
          project_source_id: id,
          status,
          record_count: integer(impact.record_count),
        };
      }
      if (impact.record_count !== null) throw invalid();
      return { project_source_id: id, status, record_count: null };
    },
  );
  if (!sources.length) throw invalid();
  return {
    revision: integer(preview.revision),
    removal_only: removalOnly,
    sources,
  };
}

export function parseRuleChanges(value: unknown): RuleChangeSummary {
  const summary = object(value);
  const seen = new Set<string>();
  return {
    revision: integer(summary.revision),
    entries: array(summary.entries, (value) => {
      const entry = object(value);
      const sourceId = string(entry.project_source_id);
      const fieldId = nullable(entry.field_id, string);
      const key = JSON.stringify([sourceId, fieldId]);
      if (!sourceId || fieldId === "" || seen.has(key)) throw invalid();
      seen.add(key);
      return {
        project_source_id: sourceId,
        field_id: fieldId,
        kind: choice(entry.kind, ["ADDED", "UPDATED", "REMOVED"]),
      };
    }),
  };
}

export function parseApprovalBlock(value: unknown) {
  return {
    code: choice(object(value).code, ["PREVIOUS_CHANGE_PENDING"] as const),
  };
}
