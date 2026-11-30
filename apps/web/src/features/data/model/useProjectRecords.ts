"use client";

import { isHttpStatus } from "@/shared/model/apiFailure";
import { useDataServices } from "./dataServices";
import { datasetKey, recordListOptions } from "./recordQueries";

import { useQuery } from "@tanstack/react-query";
import type { ActiveSchema } from "@/features/projects/types/activeSchema";
import type { ProjectDetails } from "@/features/projects/types/projectApi";
import { useRecordCriteria } from "./useRecordCriteria";
import { useProjectRecordDetail } from "./useProjectRecordDetail";
import { useProjectRecordPublication } from "./useProjectRecordPublication";

const RECORD_LIST_POLL_INTERVAL_MS = 8_000;

export function useProjectRecords(
  projectId: string,
  schema: ActiveSchema,
  project: ProjectDetails | undefined,
  refreshSchema: () => void,
) {
  const { records } = useDataServices();
  const version = schema.schemaVersion;
  const service = records(projectId, version);
  const { criteria, restartAt, restart, setCursor, filters, sort, fields } =
    useRecordCriteria();
  const key = datasetKey(projectId, version);
  const currentJobId = project?.currentJobId ?? null;
  const visible = useQuery({
    ...recordListOptions(service, key, criteria, restartAt),
    refetchInterval: ({ state }) =>
      currentJobId && state.status === "success"
        ? RECORD_LIST_POLL_INTERVAL_MS
        : false,
  });
  if (criteria.cursor !== null && isHttpStatus(visible.error, 409)) {
    restart(visible.errorUpdatedAt);
  }
  const { detail, openRecordId, setRecordId, listDenied, obsolete } =
    useProjectRecordDetail(service, key, visible);
  useProjectRecordPublication(
    projectId,
    version,
    project,
    listDenied,
    obsolete,
    refreshSchema,
  );
  function next() {
    const cursor = visible.data?.nextCursor;
    if (cursor && visible.isSuccess && !visible.isFetching) setCursor(cursor);
  }
  const fieldsInOrder = [...schema.fields].sort(
    (left, right) =>
      (left.displayOrder ?? Infinity) - (right.displayOrder ?? Infinity),
  );
  const selectedFields = criteria.fields.length
    ? fieldsInOrder.filter(({ apiName }) => criteria.fields.includes(apiName))
    : fieldsInOrder;
  const hasRecords = !!visible.data?.records.length;
  const showControls =
    hasRecords ||
    visible.isPending ||
    criteria.filters.length > 0 ||
    criteria.fields.length > 0 ||
    criteria.sort.field !== "record_id" ||
    criteria.sort.direction !== "asc" ||
    criteria.cursor !== null;
  return {
    visible,
    listErrorMessage: isHttpStatus(visible.error, 401, 403)
      ? "You don’t have permission to view these records."
      : isHttpStatus(visible.error, 429)
        ? "Too many requests. Wait a moment and try again."
        : "We couldn’t load records.",
    fieldsInOrder,
    selectedFields,
    hasRecords,
    showControls,
    openRecordId: obsolete ? undefined : openRecordId,
    retryList: () => void visible.refetch({ cancelRefetch: false }),
    retryDetail: () => void detail.refetch(),
    cannotFindRecord: isHttpStatus(detail.error, 404),
    cursorRestarted: restartAt !== undefined && criteria.cursor === null,
    obsolete,
    detail,
    setRecordId,
    criteria,
    filters,
    sort,
    fields,
    next,
  };
}
