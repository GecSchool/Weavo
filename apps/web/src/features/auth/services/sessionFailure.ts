import { ApiError } from "@/shared/types/ApiError";

export function sessionChanged() {
  return new ApiError({
    kind: "canceled",
    code: "SESSION_CHANGED",
    message: "The original session is no longer available.",
    retryable: false,
  });
}
