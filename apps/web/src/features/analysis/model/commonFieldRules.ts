import type { AnalysisField, CandidateChanges } from "../types/analysis";

const RESERVED_API_FIELD_NAMES = new Set([
  "record_id",
  "source_id",
  "source_url",
  "project_id",
  "collected_at",
]);

export function validateField(
  field: AnalysisField,
  otherFields: AnalysisField[],
) {
  if (!field.display_name.trim()) return "Enter a display name.";
  if (
    !/^[a-z][a-z0-9]*(?:_[a-z0-9]+)*$/.test(field.api_name) ||
    field.api_name.length > 64 ||
    RESERVED_API_FIELD_NAMES.has(field.api_name)
  ) {
    return "Use a non-reserved API name in lowercase snake_case, up to 64 characters.";
  }
  if (
    otherFields.some(
      (other) =>
        other.field_id !== field.field_id && other.api_name === field.api_name,
    )
  ) {
    return "This API name is already in use.";
  }
  if (
    !Number.isSafeInteger(field.display_order) ||
    field.display_order < 0 ||
    otherFields.some(
      (other) =>
        other.field_id !== field.field_id &&
        other.display_order === field.display_order,
    )
  ) {
    return "Use a unique display order of zero or greater.";
  }
}

export function fieldChange(
  field: AnalysisField,
  previous?: AnalysisField,
): CandidateChanges {
  const value: NonNullable<CandidateChanges["fields"]>[number] = {
    field_id: field.field_id,
  };
  if (!previous || field.api_name !== previous.api_name)
    value.api_name = field.api_name;
  if (!previous || field.display_name !== previous.display_name)
    value.display_name = field.display_name;
  if (!previous || field.type !== previous.type) value.type = field.type;
  if (!previous || field.display_order !== previous.display_order)
    value.display_order = field.display_order;
  if (!previous || field.description !== previous.description)
    value.description = field.description;
  if (!previous) value.nullable = true;
  return Object.keys(value).length > 1 ? { fields: [value] } : {};
}

export function reapplyCommonField(
  base: AnalysisField,
  edited: AnalysisField,
  latest: AnalysisField,
): AnalysisField {
  return { ...latest, ...fieldChange(edited, base).fields?.[0] };
}
