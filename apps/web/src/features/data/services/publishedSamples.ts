import type { AxiosInstance } from "axios";
import { ApiError } from "@/shared/types/ApiError";
import { isResponseObject } from "@/shared/services/responseReaders";
import { recordsPath } from "./recordsPath";
import { readVersionedRecords } from "./recordsResponse";

function invalid() {
  return new ApiError({
    kind: "http",
    code: "INVALID_ANALYSIS_RESPONSE",
    message: "Control returned invalid analysis data.",
    retryable: false,
  });
}

function object(value: unknown) {
  if (isResponseObject(value)) return value;
  throw invalid();
}

export async function loadPublishedSamples(
  client: AxiosInstance,
  projectId: string,
  version: number,
  signal?: AbortSignal,
) {
  const { data } = await client.get<unknown>(recordsPath(projectId, version), {
    signal,
    params: { limit: 3 },
  });
  const { records } = readVersionedRecords(data, version, invalid);
  return records.map(object);
}
