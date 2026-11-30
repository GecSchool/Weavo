import type { ActiveSchema } from "@/features/projects/types/activeSchema";
import type { AnalysisField, Candidate } from "../types/analysis";

type FieldChange = {
  label: string;
  before: string;
  after: string;
  structural: boolean;
};

function structure(
  field: Pick<AnalysisField, "api_name" | "type" | "nullable">,
) {
  return `${field.api_name} · ${field.type} · ${field.nullable ? "Nullable" : "Required"}`;
}

export function compareFields(active: ActiveSchema, candidate: Candidate) {
  const changes: FieldChange[] = [];
  for (const field of active.fields) {
    const label = field.displayName;
    const replacement = candidate.fields.find(
      (item) => item.field_id === field.fieldId,
    );
    if (!replacement) {
      changes.push({
        label,
        before: structure({
          api_name: field.apiName,
          type: field.type,
          nullable: field.nullable,
        }),
        after: "Removed",
        structural: true,
      });
      continue;
    }
    if (
      field.apiName !== replacement.api_name ||
      field.type !== replacement.type ||
      field.nullable !== replacement.nullable
    ) {
      changes.push({
        label,
        before: structure({
          api_name: field.apiName,
          type: field.type,
          nullable: field.nullable,
        }),
        after: structure(replacement),
        structural: true,
      });
    }
    if (field.displayName !== replacement.display_name) {
      changes.push({
        label: `${label} · Display name`,
        before: field.displayName,
        after: replacement.display_name,
        structural: false,
      });
    }
    if (
      field.description !== undefined &&
      field.description !== replacement.description
    ) {
      changes.push({
        label: `${label} · Description`,
        before: field.description ?? "—",
        after: replacement.description ?? "—",
        structural: false,
      });
    }
    if (
      field.displayOrder != null &&
      field.displayOrder !== replacement.display_order
    ) {
      changes.push({
        label: `${label} · Order`,
        before: String(field.displayOrder + 1),
        after: String(replacement.display_order + 1),
        structural: false,
      });
    }
  }
  for (const field of candidate.fields) {
    if (!active.fields.some((item) => item.fieldId === field.field_id)) {
      changes.push({
        label: field.display_name,
        before: "—",
        after: structure(field),
        structural: true,
      });
    }
  }
  return changes;
}

export function describeSchemaChange(
  active: ActiveSchema,
  candidate: Candidate,
) {
  const changes = compareFields(active, candidate);
  const replacesVersion = changes.some(({ structural }) => structural);
  return {
    changes,
    replacesVersion,
    draftVersion: active.schemaVersion + (replacesVersion ? 1 : 0),
  };
}
