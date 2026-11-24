import type { ProjectRecord, RecordField } from "../types/records";

function website(value: string | null) {
  if (!value) return null;
  try {
    const url = new URL(value);
    return url.protocol === "http:" || url.protocol === "https:"
      ? url.href
      : null;
  } catch {
    return null;
  }
}

export function recordDetailLinks(
  record: ProjectRecord | undefined,
  fields: RecordField[],
) {
  return {
    source: website(record?.sourceUrl ?? null),
    list: fields.some(({ api_name }) => api_name === "list_url")
      ? null
      : record?.listUrl,
  };
}
