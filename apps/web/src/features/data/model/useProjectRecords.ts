"use client";

import { isHttpStatus } from "@/shared/model/apiFailure";
import { useDataServices } from "./dataServices";
import {
  datasetKey,
  recordListOptions,
  recordDetailOptions,
} from "./recordQueries";

import { useEffect, useRef, useState } from "react";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import type { ActiveSchema } from "@/features/analysis/types/analysis";
import type { ProjectDetails } from "@/features/projects/types/projectApi";
import type {
  RecordsCriteria,
  RecordsFilter,
  RecordsSort,
} from "../types/records";
import { sourceIdFilter } from "./recordFilters";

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

const refreshInterval = 8_000;

export function useProjectRecords(
  projectId: string,
  schema: ActiveSchema,
  project: ProjectDetails | undefined,
  refreshSchema: () => void,
) {
  const { records } = useDataServices();
  const cache = useQueryClient();
  const version = schema.schema_version;
  const service = records(projectId, version);
  const [{ criteria, restartAt }, setRequest] = useState<RecordsRequest>({
    criteria: defaultCriteria,
  });
  const [recordId, setRecordId] = useState<number>();
  const [confirmedRevision, setConfirmedRevision] = useState<number>();
  const key = datasetKey(projectId, version);
  const currentJobId = project?.currentJobId ?? null;
  const sourceUpdates = JSON.stringify(
    project?.sources
      .map(({ id, lastSuccessAt }) => [id, lastSuccessAt] as const)
      .sort(([left], [right]) => left.localeCompare(right)) ?? [],
  );
  const visible = useQuery({
    ...recordListOptions(service, key, criteria, restartAt),
    refetchInterval: ({ state }) =>
      currentJobId && state.status === "success" ? refreshInterval : false,
  });
  if (criteria.cursor !== null && isHttpStatus(visible.error, 409)) {
    setRequest({
      criteria: { ...criteria, cursor: null },
      restartAt: visible.errorUpdatedAt,
    });
  }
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
  const refreshed = useRef(false);
  const previousPublication = useRef({
    currentJobId,
    sourceUpdates,
  });
  useEffect(() => {
    if (listDenied) {
      cache.removeQueries({
        queryKey: datasetKey(projectId, version),
        type: "inactive",
      });
    }
  }, [cache, listDenied, projectId, version]);
  useEffect(() => {
    if (!obsolete) {
      refreshed.current = false;
    } else if (!refreshed.current) {
      refreshed.current = true;
      refreshSchema();
    }
  }, [obsolete, refreshSchema]);
  useEffect(() => {
    const previous = previousPublication.current;
    previousPublication.current = { currentJobId, sourceUpdates };
    if (
      (previous.currentJobId && previous.currentJobId !== currentJobId) ||
      previous.sourceUpdates !== sourceUpdates
    ) {
      void cache.invalidateQueries({
        queryKey: datasetKey(projectId, version),
      });
    }
  }, [cache, currentJobId, sourceUpdates, projectId, version]);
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
  function next() {
    const cursor = visible.data?.nextCursor;
    if (cursor && visible.isSuccess && !visible.isFetching)
      setRequest((old) => ({ ...old, criteria: { ...old.criteria, cursor } }));
  }
  const sourceFilter = detail.isSuccess
    ? sourceIdFilter(detail.data.sourceId)
    : undefined;
  const alreadyFiltered =
    sourceFilter &&
    criteria.filters.some(
      (filter) =>
        filter.field === sourceFilter.field &&
        filter.value === sourceFilter.value,
    );
  function filterCurrentSource() {
    if (!sourceFilter || alreadyFiltered) return;
    filters([
      ...criteria.filters.filter(({ field }) => field !== sourceFilter.field),
      sourceFilter,
    ]);
    setRecordId(undefined);
  }
  const fieldsInOrder = [...schema.fields].sort(
    (left, right) =>
      (left.display_order ?? Infinity) - (right.display_order ?? Infinity),
  );
  const selectedFields = criteria.fields.length
    ? fieldsInOrder.filter(({ api_name }) => criteria.fields.includes(api_name))
    : fieldsInOrder;
  const hasRecords = !!visible.data?.records.length;
  const showControls =
    hasRecords ||
    criteria.filters.length > 0 ||
    criteria.fields.length > 0 ||
    criteria.sort.field !== "record_id" ||
    criteria.sort.direction !== "asc" ||
    criteria.cursor !== null;
  return {
    visible,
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
    filterCurrentSource:
      sourceFilter && !alreadyFiltered ? filterCurrentSource : undefined,
  };
}
