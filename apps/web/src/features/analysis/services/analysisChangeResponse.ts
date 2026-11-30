import {
  array,
  choice,
  integer,
  invalid,
  nullable,
  object,
  string,
} from "./analysisResponseValues";
import type { RuleChangeSummary } from "../types/analysis";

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
