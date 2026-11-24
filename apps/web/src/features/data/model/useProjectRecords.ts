"use client";

import { useEffect, useRef, useState } from "react";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import type { ActiveSchema } from "@/features/analysis/types/analysis";
import { loadActiveSchema } from "@/features/analysis/services/analysisService";
import { useWebRuntime } from "@/features/auth/model/AuthProvider";
import { useProjectDetails } from "@/features/projects/model/useProjectDetails";
import type { ProjectDetails } from "@/features/projects/types/projectApi";
import { ApiError } from "@/shared/types/ApiError";
import { createRecordService } from "../services/recordService";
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

function canKeepDataset(error: unknown) {
  return (
    error === null ||
    (error instanceof ApiError &&
      (error.kind === "network" ||
        error.kind === "timeout" ||
        (error.status !== undefined && error.status >= 500)))
  );
}

export function useProjectDataset(projectId: string) {
  const { clients } = useWebRuntime();
  const project = useProjectDetails(projectId, ({ state }) =>
    state.status === "success" ? refreshInterval : false,
  );
  const schema = useQuery({
    queryKey: ["projects", projectId, "schema"],
    queryFn: ({ signal }) =>
      loadActiveSchema(clients.control, projectId, signal),
    enabled: project.isSuccess,
    refetchInterval: ({ state }) =>
      state.status === "success" ? refreshInterval : false,
  });
  const metadataFailed = project.isError || schema.isError;
  const canShowConfirmedView =
    metadataFailed &&
    !!project.data &&
    !!schema.data &&
    canKeepDataset(project.error) &&
    canKeepDataset(schema.error);
  return {
    project,
    schema,
    metadataFailed,
    canShowConfirmedView,
    retryMetadata: () =>
      void (project.isError ? project.refetch() : schema.refetch()),
    refreshSchema: () => void schema.refetch(),
  };
}

function isStatus(error: unknown, status: number) {
  return error instanceof ApiError && error.status === status;
}

export function useProjectRecords(
  projectId: string,
  schema: ActiveSchema,
  project: ProjectDetails | undefined,
  refreshSchema: () => void,
) {
  const { clients } = useWebRuntime();
  const cache = useQueryClient();
  const version = schema.schema_version;
  const service = createRecordService(clients.data, projectId, version);
  const [{ criteria, restartAt }, setRequest] = useState<RecordsRequest>({
    criteria: defaultCriteria,
  });
  const [recordId, setRecordId] = useState<number>();
  const [confirmedRevision, setConfirmedRevision] = useState<number>();
  const key = ["projects", projectId, "records", version] as const;
  const currentJobId = project?.currentJobId ?? null;
  const sourceUpdates = JSON.stringify(
    project?.sources
      .map(({ id, lastSuccessAt }) => [id, lastSuccessAt] as const)
      .sort(([left], [right]) => left.localeCompare(right)) ?? [],
  );
  const visible = useQuery({
    queryKey:
      restartAt === undefined
        ? [...key, criteria]
        : [...key, criteria, restartAt],
    queryFn: ({ signal }) => service.list(criteria, signal),
    refetchInterval: ({ state }) =>
      currentJobId && state.status === "success" ? refreshInterval : false,
  });
  if (criteria.cursor !== null && isStatus(visible.error, 409)) {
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
  const listDenied =
    isStatus(visible.error, 401) || isStatus(visible.error, 403);
  const openRecordId = listDenied ? undefined : recordId;
  if (listDenied && recordId !== undefined) setRecordId(undefined);
  const detail = useQuery({
    queryKey: [...key, "detail", openRecordId, confirmedRevision],
    queryFn: ({ signal }) => service.get(openRecordId!, signal),
    enabled: openRecordId !== undefined,
  });
  const obsolete = isStatus(visible.error, 410) || isStatus(detail.error, 410);
  const refreshed = useRef(false);
  const previousPublication = useRef({
    currentJobId,
    sourceUpdates,
  });
  useEffect(() => {
    if (listDenied) {
      cache.removeQueries({
        queryKey: ["projects", projectId, "records", version],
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
        queryKey: ["projects", projectId, "records", version],
      });
    }
  }, [cache, currentJobId, sourceUpdates, projectId, version]);
  function filters(items: RecordsFilter[]) {
    setRequest(({ criteria }) => ({
      criteria: { ...criteria, filters: items, cursor: null },
    }));
  }
  function sort(sort: RecordsSort) {
    setRequest(({ criteria }) => ({
      criteria: { ...criteria, sort, cursor: null },
    }));
  }
  function fields(fields: string[]) {
    setRequest(({ criteria }) => ({
      criteria: { ...criteria, fields, cursor: null },
    }));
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
    cannotFindRecord: isStatus(detail.error, 404),
    cursorRestarted: restartAt !== undefined && criteria.cursor === null,
    obsolete,
    detail,
    recordId: openRecordId,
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
