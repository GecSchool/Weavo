import { completeHttpUrl } from "@/shared/model/completeHttpUrl";
import type {
  FilterOperator,
  RecordField,
  RecordsFilter,
} from "../types/records";

const fieldOperators: Record<RecordField["type"], FilterOperator[]> = {
  string: ["eq", "contains", "is_null"],
  number: ["eq", "gt", "gte", "lt", "lte", "is_null"],
  date: ["eq", "gt", "gte", "lt", "lte", "is_null"],
  datetime: ["eq", "gt", "gte", "lt", "lte", "is_null"],
  boolean: ["eq", "is_null"],
  url: ["eq", "is_null"],
};

export const operatorLabels: Record<FilterOperator, string> = {
  eq: "Equals",
  contains: "Contains",
  gt: "Greater than",
  gte: "At least",
  lt: "Less than",
  lte: "At most",
  is_null: "Is null",
};

export const recordIdField: RecordField = {
  fieldId: "record_id",
  apiName: "record_id",
  displayName: "Record ID",
  type: "number",
};

const systemFields: RecordField[] = [
  recordIdField,
  {
    fieldId: "collected_at",
    apiName: "collected_at",
    displayName: "Collected at",
    type: "datetime",
  },
  {
    fieldId: "source_id",
    apiName: "source_id",
    displayName: "Source ID",
    type: "string",
  },
];

const sourceIdPattern =
  /^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/;
const dateTimePattern =
  /^(\d{4}-\d{2}-\d{2})T(?:[01]\d|2[0-3]):[0-5]\d(?::[0-5]\d(?:\.\d{1,3})?)?(Z|[+-](?:[01]\d|2[0-3]):[0-5]\d)?$/;

export function recordControlsFields(fields: RecordField[]) {
  return [...fields, ...systemFields];
}

export function operatorsForField(field: RecordField): FilterOperator[] {
  return field.apiName === "source_id" ? ["eq"] : fieldOperators[field.type];
}

export function sourceIdFilter(value: string): RecordsFilter | undefined {
  const normalized = value.trim().toLowerCase();
  if (!sourceIdPattern.test(normalized)) return;
  return { field: "source_id", operator: "eq", value: normalized };
}

function validCalendarDate(value: string) {
  if (!/^\d{4}-\d{2}-\d{2}$/.test(value)) return false;
  const date = new Date(`${value}T00:00:00Z`);
  return (
    Number.isFinite(date.valueOf()) && date.toISOString().startsWith(value)
  );
}

export function filterValue(
  field: RecordField,
  operator: FilterOperator,
  value: string,
): string | undefined {
  if (!operatorsForField(field).includes(operator)) return;
  if (field.apiName === "source_id") return sourceIdFilter(value)?.value;
  if (operator === "is_null" || field.type === "boolean")
    return /^(true|false)$/.test(value) ? value : undefined;
  if (field.type === "string") return value;
  if (field.type === "number")
    return value.trim() && Number.isFinite(Number(value)) ? value : undefined;
  if (field.type === "date")
    return validCalendarDate(value) ? value : undefined;
  if (field.type === "datetime") {
    const parts = dateTimePattern.exec(value);
    if (!parts || !validCalendarDate(parts[1])) return;
    const date = new Date(value);
    if (!Number.isFinite(date.valueOf())) return;
    if (!parts[2]) {
      const localTime = new Date(
        date.valueOf() - date.getTimezoneOffset() * 60_000,
      );
      if (!localTime.toISOString().startsWith(value.slice(0, 16))) return;
    }
    return date.toISOString();
  }
  try {
    const completed = completeHttpUrl(value);
    const url = new URL(completed);
    if (url.protocol === "http:" || url.protocol === "https:") return completed;
  } catch {
    return;
  }
}

export function duplicateFilter(
  filters: RecordsFilter[],
  filter: RecordsFilter,
) {
  return filters.some(
    (item) => item.field === filter.field && item.operator === filter.operator,
  );
}

export function recordFieldOptions(fields: RecordField[]) {
  return fields.map(({ apiName, displayName }) => ({
    value: apiName,
    label: displayName,
  }));
}

export function selectedRecordFields(
  selected: string[],
  fields: RecordField[],
) {
  return selected.length === fields.length ? [] : selected;
}
