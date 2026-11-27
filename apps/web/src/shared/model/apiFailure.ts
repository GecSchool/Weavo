import { ApiError } from "@/shared/types/ApiError";

export function isCanceledRequest(error: unknown) {
  return error instanceof ApiError && error.kind === "canceled";
}

export function isRejectedRequest(error: unknown) {
  return (
    error instanceof ApiError &&
    error.kind === "http" &&
    error.status !== undefined &&
    error.status >= 400 &&
    error.status < 500 &&
    error.status !== 408
  );
}

export function isTransientReadError(error: unknown) {
  return (
    error instanceof ApiError &&
    (error.kind === "network" ||
      error.kind === "timeout" ||
      (error.status !== undefined && error.status >= 500))
  );
}

export function mayHaveApplied(error: unknown) {
  return !isCanceledRequest(error) && !isRejectedRequest(error);
}

export function isHttpStatus(error: unknown, ...statuses: number[]) {
  return (
    error instanceof ApiError &&
    error.status !== undefined &&
    statuses.includes(error.status)
  );
}
