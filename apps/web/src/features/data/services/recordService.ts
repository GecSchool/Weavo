import type { AxiosInstance } from "axios";
import { ApiError } from "@/shared/types/ApiError";
import type {
  ProjectRecord,
  RecordsCriteria,
  RecordsPage,
  RecordValue,
} from "../types/records";

function invalid() {
  return new ApiError({
    kind: "http",
    code: "INVALID_RECORD_RESPONSE",
    message: "Data returned an unexpected record response.",
    retryable: false,
  });
}

function object(value: unknown): Record<string, unknown> {
  if (value && typeof value === "object" && !Array.isArray(value))
    return value as Record<string, unknown>;
  throw invalid();
}

function integer(value: unknown): number {
  if (typeof value === "number" && Number.isSafeInteger(value) && value >= 0)
    return value;
  throw invalid();
}

function optionalText(value: unknown) {
  if (value == null) return null;
  if (typeof value !== "string") throw invalid();
  return value;
}

function isValue(value: unknown): value is RecordValue {
  return (
    value === null ||
    typeof value === "string" ||
    typeof value === "boolean" ||
    (typeof value === "number" && Number.isFinite(value))
  );
}

function parseRecord(value: unknown): ProjectRecord {
  const data = object(value);
  if (typeof data.source_id !== "string" || !data.source_id) throw invalid();
  return {
    id: integer(data.record_id),
    sourceId: data.source_id,
    sourceUrl: optionalText(data.source_url),
    listUrl: optionalText(data.list_url),
    collectedAt: optionalText(data.collected_at),
    values: Object.fromEntries(
      Object.entries(data).filter((entry): entry is [string, RecordValue] =>
        isValue(entry[1]),
      ),
    ),
  };
}

export function recordsPath(projectId: string, version: number) {
  return `/api/projects/${encodeURIComponent(projectId)}/v${version}/records`;
}

export function criteriaParams(criteria: RecordsCriteria) {
  const params = new URLSearchParams({
    sort_by: criteria.sort.field,
    sort_order: criteria.sort.direction,
  });
  if (criteria.cursor !== null) params.set("cursor", criteria.cursor);
  if (criteria.fields.length) params.set("fields", criteria.fields.join(","));
  for (const filter of criteria.filters)
    params.append(`filter[${filter.field}][${filter.operator}]`, filter.value);
  return params;
}

export function createRecordService(
  client: AxiosInstance,
  projectId: string,
  version: number,
) {
  const path = recordsPath(projectId, version);
  return {
    async list(
      criteria: RecordsCriteria,
      signal?: AbortSignal,
    ): Promise<RecordsPage> {
      const { data } = await client.get<unknown>(path, {
        params: criteriaParams(criteria),
        signal,
      });
      const body = object(data);
      const meta = object(body.meta);
      if (
        !Array.isArray(body.data) ||
        meta.schema_version !== version ||
        typeof meta.has_more !== "boolean" ||
        meta.returned_count !== body.data.length ||
        !Object.hasOwn(meta, "next_cursor")
      )
        throw invalid();
      const nextCursor = optionalText(meta.next_cursor);
      if (meta.has_more && (!nextCursor || nextCursor === criteria.cursor))
        throw invalid();
      return {
        records: body.data.map(parseRecord),
        revision: integer(meta.dataset_revision),
        nextCursor: meta.has_more ? nextCursor : null,
      };
    },
    async get(id: number, signal?: AbortSignal): Promise<ProjectRecord> {
      const { data } = await client.get<unknown>(`${path}/${id}`, { signal });
      const result = parseRecord(object(data).data);
      if (result.id !== id) throw invalid();
      return result;
    },
  };
}
