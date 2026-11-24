import type { ActiveSchema } from "@/features/analysis/types/analysis";

export type RecordField = Pick<
  ActiveSchema["fields"][number],
  "field_id" | "api_name" | "display_name" | "type" | "display_order"
>;
export type FilterOperator =
  "eq" | "contains" | "gt" | "gte" | "lt" | "lte" | "is_null";
export type RecordsFilter = {
  field: string;
  operator: FilterOperator;
  value: string;
};
export type RecordsSort = { field: string; direction: "asc" | "desc" };
export type RecordsCriteria = {
  filters: RecordsFilter[];
  sort: RecordsSort;
  fields: string[];
  cursor: string | null;
};
export type RecordValue = string | number | boolean | null;
export type ProjectRecord = {
  id: number;
  sourceId: string;
  sourceUrl: string | null;
  listUrl: string | null;
  collectedAt: string | null;
  values: Record<string, RecordValue>;
};
export type RecordsPage = {
  records: ProjectRecord[];
  revision: number;
  nextCursor: string | null;
};
