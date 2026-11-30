import {
  isResponseObject,
  readResponseArray,
} from "@/shared/services/responseReaders";
import { ApiError } from "@/shared/types/ApiError";
export function invalid() {
  return new ApiError({
    kind: "http",
    code: "INVALID_ANALYSIS_RESPONSE",
    message: "Control returned invalid analysis data.",
    retryable: false,
  });
}

export function object(value: unknown): Record<string, unknown> {
  if (isResponseObject(value)) return value;
  throw invalid();
}

export function string(value: unknown) {
  if (typeof value !== "string") throw invalid();
  return value;
}

export function integer(value: unknown) {
  if (typeof value !== "number" || !Number.isSafeInteger(value) || value < 0)
    throw invalid();
  return value;
}

export function nullable<T>(value: unknown, parse: (value: unknown) => T) {
  return value === null ? null : parse(value);
}

export function array<T>(value: unknown, parse: (value: unknown) => T) {
  return readResponseArray(value, parse, invalid);
}

export function choice<T extends string>(
  value: unknown,
  values: readonly T[],
): T {
  const parsed = values.find((item) => item === value);
  if (!parsed) throw invalid();
  return parsed;
}

export function optionalString(value: unknown) {
  return value === undefined ? undefined : string(value);
}
