import { completeHttpUrl } from "@/shared/model/completeHttpUrl";
import { useState } from "react";
import type {
  RecordField,
  FilterOperator,
  RecordsFilter,
} from "../types/records";
import {
  duplicateFilter,
  filterValue,
  operatorsForField,
} from "./recordFilters";

export function useRecordFilter(
  fields: RecordField[],
  filters: RecordsFilter[],
  onAdd: (filter: RecordsFilter) => void,
) {
  const [field, setField] = useState(fields[0]);
  const [operator, setOperator] = useState<FilterOperator>("eq");
  const [value, setValue] = useState("");
  const [error, setError] = useState("");
  const operators = operatorsForField(field);
  const bySource = field.apiName === "source_id";
  function submit() {
    const parsed = filterValue(field, operator, value);
    if (parsed === undefined)
      return setError(
        bySource
          ? "Enter a valid Source ID."
          : "Enter a value that matches the selected field and operator.",
      );
    const filter = { field: field.apiName, operator, value: parsed };
    if (duplicateFilter(filters, filter))
      return setError(
        "Remove the existing condition for the same field and operator first.",
      );
    onAdd(filter);
  }
  function changeField(name: string) {
    const next = fields.find(({ apiName }) => apiName === name);
    if (!next) return;
    setField(next);
    changeOperator("eq");
  }

  function changeOperator(next: string) {
    if (!operators.includes(next as FilterOperator)) return;
    setOperator(next as FilterOperator);
    changeValue("");
  }

  function changeValue(next: string) {
    setValue(next);
    setError("");
  }

  function completeUrlInput() {
    if (field.type !== "url" || operator !== "eq") return;
    const completed = completeHttpUrl(value);
    if (completed !== value) changeValue(completed);
  }

  return {
    field,
    operator,
    value,
    error,
    operators,
    bySource,
    submit,
    changeField,
    changeOperator,
    changeValue,
    completeUrlInput,
  };
}
