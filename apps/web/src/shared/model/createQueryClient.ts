import { QueryClient } from "@tanstack/react-query";
import { ApiError } from "@/shared/types/ApiError";

export function createQueryClient() {
  return new QueryClient({
    defaultOptions: {
      queries: {
        retry: (failureCount, error) =>
          failureCount === 0 &&
          error instanceof ApiError &&
          error.retryable &&
          (error.kind === "network" ||
            error.kind === "timeout" ||
            (error.status !== undefined && error.status >= 500)),
      },
      mutations: { retry: false },
    },
  });
}
