export function isResponseObject(
  value: unknown,
): value is Record<string, unknown> {
  return value !== null && typeof value === "object" && !Array.isArray(value);
}

export function readResponseArray<T>(
  value: unknown,
  parse: (value: unknown) => T,
  invalid: () => Error,
): T[] {
  if (!Array.isArray(value)) throw invalid();
  return value.map(parse);
}
