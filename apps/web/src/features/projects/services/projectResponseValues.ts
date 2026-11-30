import {
  isResponseObject,
  readResponseArray,
} from "@/shared/services/responseReaders";
import { ApiError } from "@/shared/types/ApiError";

export function invalidProjectResponse() {
  return new ApiError({
    kind: "http",
    code: "INVALID_PROJECT_RESPONSE",
    message: "Control returned an unexpected project response.",
    retryable: false,
  });
}

export function asRecord(
  value: unknown,
  invalid = invalidProjectResponse,
): Record<string, unknown> {
  if (isResponseObject(value)) return value;
  throw invalid();
}

export function asString(value: unknown, invalid = invalidProjectResponse) {
  if (typeof value === "string" && value.trim()) return value;
  throw invalid();
}

export function nullableString(
  value: unknown,
  invalid = invalidProjectResponse,
) {
  return value === null ? null : asString(value, invalid);
}

export function nullableCount(
  value: unknown,
  invalid = invalidProjectResponse,
) {
  if (value === null) return null;
  if (typeof value === "number" && Number.isInteger(value) && value >= 0)
    return value;
  throw invalid();
}

export function listOf<T>(value: unknown, parse: (item: unknown) => T) {
  return readResponseArray(value, parse, invalidProjectResponse);
}
