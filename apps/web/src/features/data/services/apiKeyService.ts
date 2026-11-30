import { isResponseObject } from "@/shared/services/responseReaders";
import type { AxiosInstance } from "axios";
import { ApiError } from "@/shared/types/ApiError";
import type { ProjectApiKey, ProjectKeyService } from "../types/apiKeys";

function invalid() {
  return new ApiError({
    kind: "http",
    code: "INVALID_API_KEY_RESPONSE",
    message: "Data returned an unexpected key response.",
    retryable: false,
  });
}
function object(value: unknown): Record<string, unknown> {
  if (isResponseObject(value)) return value;
  throw invalid();
}
function text(value: unknown) {
  if (typeof value !== "string" || !value.trim()) throw invalid();
  return value;
}
function parseKey(value: unknown): ProjectApiKey {
  const data = object(value);
  const lastUsedAt =
    data.last_used_at === null ? null : text(data.last_used_at);
  if (lastUsedAt && !Number.isFinite(Date.parse(lastUsedAt))) throw invalid();
  return { id: text(data.key_id), name: text(data.name), lastUsedAt };
}

export function createApiKeyService(
  client: AxiosInstance,
  projectId: string,
): ProjectKeyService {
  const path = `/api/projects/${encodeURIComponent(projectId)}/keys`;
  return {
    async list(signal) {
      const { data } = await client.get<unknown>(path, { signal });
      const keys = object(data).keys;
      if (!Array.isArray(keys)) throw invalid();
      return keys.map(parseKey);
    },
    async create(name) {
      const response = await client.post<unknown>(path, { name });
      if (response.status !== 201) throw invalid();
      const data = object(response.data);
      return { id: text(data.key_id), secret: text(data.secret) };
    },
    async revoke(keyId) {
      const response = await client.delete(
        `${path}/${encodeURIComponent(keyId)}`,
      );
      if (response.status !== 204) throw invalid();
    },
  };
}
