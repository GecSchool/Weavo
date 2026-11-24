import { QueryClient } from "@tanstack/react-query";
import { isTransientReadError } from "./apiFailure";
import { ApiError } from "@/shared/types/ApiError";

export function createQueryClient() {
  return new QueryClient({
    defaultOptions: {
      queries: {
        retry: (failureCount, error) =>
          failureCount === 0 &&
          error instanceof ApiError &&
          error.retryable &&
          isTransientReadError(error),
      },
      mutations: { retry: false },
    },
  });
}
