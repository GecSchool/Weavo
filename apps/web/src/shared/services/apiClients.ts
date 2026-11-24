import axios, { type AxiosInstance, type CreateAxiosDefaults } from "axios";
import { ApiError } from "@/shared/types/ApiError";

function isObject(value: unknown): value is Record<string, unknown> {
  return value !== null && typeof value === "object" && !Array.isArray(value);
}

function httpErrorBody(value: unknown): Record<string, unknown> {
  if (!isObject(value)) return {};
  if (isObject(value.error)) return value.error;
  if (typeof value.code !== "string") return {};
  const { code, message, retryable, details, ...context } = value;
  return {
    code,
    message,
    retryable,
    details: isObject(details)
      ? details
      : Object.keys(context).length
        ? context
        : undefined,
  };
}

export function normalizeApiError(error: unknown): unknown {
  if (!axios.isAxiosError<unknown>(error)) {
    return error;
  }

  if (error.response) {
    const { data, status } = error.response;
    const body = httpErrorBody(data);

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

export function createWeavoClient(configure?: (client: AxiosInstance) => void) {
  return createApiClient(
    { baseURL: process.env.NEXT_PUBLIC_API_BASE_URL ?? "" },
    configure,
  );
}
