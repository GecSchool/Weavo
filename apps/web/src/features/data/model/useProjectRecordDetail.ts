import { useState } from "react";
import { useQuery, type UseQueryResult } from "@tanstack/react-query";
import { isHttpStatus } from "@/shared/model/apiFailure";
import type { RecordsPage, RecordService } from "../types/records";
import { recordDetailOptions, type datasetKey } from "./recordQueries";

export function useProjectRecordDetail(
  service: RecordService,
  key: ReturnType<typeof datasetKey>,
  visible: UseQueryResult<RecordsPage, Error>,
) {
  const [recordId, setRecordId] = useState<number>();
  const [confirmedRevision, setConfirmedRevision] = useState<number>();
  const observedRevision = visible.isSuccess
    ? visible.data.revision
    : undefined;
  if (
    observedRevision !== undefined &&
    (confirmedRevision === undefined || observedRevision > confirmedRevision)
  ) {
    setConfirmedRevision(observedRevision);
  }
  const listDenied = isHttpStatus(visible.error, 401, 403);
  const openRecordId = listDenied ? undefined : recordId;
  if (listDenied && recordId !== undefined) setRecordId(undefined);
  const detail = useQuery({
    ...recordDetailOptions(service, key, openRecordId, confirmedRevision),
  });
  const obsolete =
    isHttpStatus(visible.error, 410) || isHttpStatus(detail.error, 410);
  return { detail, openRecordId, setRecordId, listDenied, obsolete };
}
