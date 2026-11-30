import { isResponseObject } from "@/shared/services/responseReaders";

export function readVersionedRecords(
  value: unknown,
  version: number,
  invalid: () => Error,
) {
  if (
    !isResponseObject(value) ||
    !isResponseObject(value.meta) ||
    value.meta.schema_version !== version ||
    !Array.isArray(value.data)
  ) {
    throw invalid();
  }

  return { records: value.data as unknown[], meta: value.meta };
}
