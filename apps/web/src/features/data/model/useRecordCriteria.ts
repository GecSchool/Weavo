import { useState } from "react";
import type {
  RecordsCriteria,
  RecordsFilter,
  RecordsSort,
} from "../types/records";

const defaultCriteria: RecordsCriteria = {
  filters: [],
  sort: { field: "record_id", direction: "asc" },
  fields: [],
  cursor: null,
};

type RecordsRequest = {
  criteria: RecordsCriteria;
  restartAt?: number;
};

export function useRecordCriteria() {
  const [{ criteria, restartAt }, setRequest] = useState<RecordsRequest>({
    criteria: defaultCriteria,
  });
  function updateCriteria(changes: Partial<Omit<RecordsCriteria, "cursor">>) {
    setRequest(({ criteria }) => ({
      criteria: { ...criteria, ...changes, cursor: null },
    }));
  }
  function filters(filters: RecordsFilter[]) {
    updateCriteria({ filters });
  }
  function sort(sort: RecordsSort) {
    updateCriteria({ sort });
  }
  function fields(fields: string[]) {
    updateCriteria({ fields });
  }
  return {
    criteria,
    restartAt,
    filters,
    sort,
    fields,
    setCursor: (cursor: string) =>
      setRequest((old) => ({ ...old, criteria: { ...old.criteria, cursor } })),
    restart: (at: number) =>
      setRequest({
        criteria: { ...criteria, cursor: null },
        restartAt: at,
      }),
  };
}
