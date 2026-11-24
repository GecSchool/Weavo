export const response = (status, data, headers) => ({ status, data, headers });
export const failure = (status, code, message, details = {}) =>
  response(status, {
    error: { code, message, details, retryable: status >= 500 },
  });
