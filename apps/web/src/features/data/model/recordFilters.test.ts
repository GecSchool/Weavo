import { formatScalarValue } from "@/shared/model/formatScalarValue";
import { describe, expect, it } from "vitest";
import {
  filterValue,
  operatorsForField,
  recordControlsFields,
  sourceIdFilter,
} from "./recordFilters";
import type { RecordField } from "../types/records";

function field(type: RecordField["type"]): RecordField {
  return { apiName: "value", fieldId: "field", displayName: "Value", type };
}

describe("record field filters", () => {
  it("exposes source equality and normalizes only valid shared UUID values", () => {
    const sourceId = "1c226765-48b1-4518-ad16-057e8998eb84";
    const source = recordControlsFields([]).find(
      ({ apiName }) => apiName === "source_id",
    );
    expect(source).toBeDefined();
    if (!source) return;
    expect(operatorsForField(source)).toEqual(["eq"]);
    expect(filterValue(source, "eq", ` ${sourceId.toUpperCase()} `)).toBe(
      sourceId,
    );
    expect(filterValue(source, "eq", "example.test/notices")).toBeUndefined();
    expect(filterValue(source, "contains", sourceId)).toBeUndefined();
    expect(sourceIdFilter(sourceId)).toEqual({
      field: "source_id",
      operator: "eq",
      value: sourceId,
    });
  });

  it("keeps equality for empty text separate from null and rejects unsupported operators", () => {
    expect(filterValue(field("string"), "eq", "")).toBe("");
    expect(filterValue(field("string"), "is_null", "true")).toBe("true");
    expect(filterValue(field("number"), "contains", "5")).toBeUndefined();
    expect(filterValue(field("boolean"), "eq", "0")).toBeUndefined();
    expect(formatScalarValue(null)).toBe("null");
    expect(formatScalarValue("")).toBe('""');
  });

  it("rejects invalid dates and normalizes a date-time with its supplied offset", () => {
    expect(filterValue(field("date"), "gte", "2026-02-30")).toBeUndefined();
    expect(filterValue(field("date"), "gte", "2026-02-28")).toBe("2026-02-28");
    expect(
      filterValue(field("datetime"), "eq", "2026-11-24T09:00:00+09:00"),
    ).toBe("2026-11-24T00:00:00.000Z");
  });

  it.each(["2026-02-30T09:00:00+09:00", "2026-11-24T24:00", "2026-11-24", "0"])(
    "rejects a datetime that cannot represent the entered value: %s",
    (value) => {
      expect(filterValue(field("datetime"), "gte", value)).toBeUndefined();
    },
  );

  it("uses the browser's local time for a datetime-local value", () => {
    expect(filterValue(field("datetime"), "gte", "2026-11-24T09:00")).toBe(
      new Date(2026, 10, 24, 9, 0).toISOString(),
    );
  });
});
