import axios, { type AxiosInstance, type CreateAxiosDefaults } from "axios";
import { ApiError } from "@/shared/types/ApiError";

function isObject(value: unknown): value is Record<string, unknown> {
  return value !== null && typeof value === "object" && !Array.isArray(value);
}

function httpErrorBody(
  value: unknown,
  status: number,
): Record<string, unknown> {
  if (!isObject(value)) return {};
  if (isObject(value.error)) return value.error;
  const { code, current_revision, errors } = value;
  if (status === 409 && code === "REVISION_CONFLICT") {
    return {
      code,
      details: Number.isSafeInteger(current_revision)
        ? { current_revision }
        : undefined,
    };
  }
  if (status === 422 && code === "INVALID_CANDIDATE") {
    return { code, details: Array.isArray(errors) ? { errors } : undefined };
  }
  return status === 409 && code === "NO_ACTIVE_SOURCES" ? { code } : {};
}

export function normalizeApiError(error: unknown): unknown {
  if (!axios.isAxiosError<unknown>(error)) {
    return error;
  }

  if (error.response) {
    const { data, status } = error.response;
    const body = httpErrorBody(data, status);

    return new ApiError({
      kind: "http",
      code: typeof body.code === "string" ? body.code : "HTTP_ERROR",
      message:
        typeof body.message === "string"
          ? body.message
          : "The service could not complete the request.",
      details: isObject(body.details) ? body.details : undefined,
      retryable:
        typeof body.retryable === "boolean" ? body.retryable : status >= 500,
      status,
    });
  }

  if (axios.isCancel(error)) {
    return new ApiError({
      kind: "canceled",
      code: "REQUEST_CANCELED",
      message: "The request was canceled.",
      retryable: false,
    });
  }

  if (error.code === "ECONNABORTED" || error.code === "ETIMEDOUT") {
    return new ApiError({
      kind: "timeout",
      code: "REQUEST_TIMEOUT",
      message: "The service took too long to respond.",
      retryable: true,
    });
  }

  return new ApiError({
    kind: "network",
    code: "NETWORK_ERROR",
    message: "Could not connect to the service.",
    retryable: true,
  });
}

export function createApiClient(
  config: CreateAxiosDefaults,
  configure?: (client: AxiosInstance) => void,
) {
  const client = axios.create({
    timeout: 15_000,
    headers: { Accept: "application/json" },
    allowAbsoluteUrls: false,
    ...config,
  });
  configure?.(client);
  client.interceptors.response.use(undefined, (error: unknown) =>
    Promise.reject(normalizeApiError(error)),
  );
  return client;
}

export function createWeavoClients(
  configure?: (
    client: AxiosInstance,
    service: "auth" | "control" | "data",
  ) => void,
) {
  const local = process.env.NODE_ENV === "development";

  return {
    auth: createApiClient(
      {
        baseURL:
          process.env.NEXT_PUBLIC_AUTH_API_URL ??
          (local ? "http://localhost:8081" : ""),
        withCredentials: true,
      },
      (client) => configure?.(client, "auth"),
    ),
    control: createApiClient(
      {
        baseURL:
          process.env.NEXT_PUBLIC_CONTROL_API_URL ??
          (local ? "http://localhost:8082" : ""),
      },
      (client) => configure?.(client, "control"),
    ),
    data: createApiClient(
      {
        baseURL:
          process.env.NEXT_PUBLIC_DATA_API_URL ??
          (local ? "http://localhost:8083" : ""),
      },
      (client) => configure?.(client, "data"),
    ),
  };
}

export type WeavoClients = ReturnType<typeof createWeavoClients>;
