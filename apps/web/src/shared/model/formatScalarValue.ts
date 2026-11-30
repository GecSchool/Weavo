export function formatScalarValue(
  value: string | number | boolean | null | undefined,
) {
  if (value === undefined) return "—";
  if (value === "") return '""';
  return String(value);
}
