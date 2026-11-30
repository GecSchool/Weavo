import type { ProjectSource } from "../types/projectApi";
import {
  asRecord,
  asString,
  invalidProjectResponse,
  nullableCount,
  nullableString,
} from "./projectResponseValues";

export function parseProjectSourceMetrics(
  value: unknown,
  invalid = invalidProjectResponse,
): Omit<ProjectSource, "listUrl"> {
  const body = asRecord(value, invalid);
  return {
    id: asString(body.project_source_id, invalid),
    status: asString(body.status, invalid),
    lastSuccessAt: nullableString(body.last_success_at, invalid),
    nextScheduledAt: nullableString(body.next_scheduled_at, invalid),
    durationMs: nullableCount(body.duration_ms, invalid),
    listItemCount: nullableCount(body.list_item_count, invalid),
    normalExtractedRecordCount: nullableCount(
      body.normal_extracted_record_count,
      invalid,
    ),
  };
}

export function projectSource(value: unknown): ProjectSource {
  const body = asRecord(value);
  return {
    ...parseProjectSourceMetrics(body),
    listUrl: asString(body.list_url),
  };
}
