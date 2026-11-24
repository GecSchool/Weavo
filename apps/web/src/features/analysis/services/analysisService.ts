import type { AxiosInstance } from "axios";
import { ApiError } from "@/shared/types/ApiError";
import {
  analysisFieldTypes,
  type ActiveSchema,
  type AnalysisError,
  type AnalysisField,
  type AnalysisSample,
  type AnalysisSnapshot,
  type AnalysisSource,
  type Candidate,
  type CandidateChanges,
  type DetailNavigation,
  type FieldConnector,
  type ListNavigation,
  type Pagination,
  type SampleField,
  type SourceRule,
} from "../types/analysis";

function invalid() {
  return new ApiError({
    kind: "http",
    code: "INVALID_ANALYSIS_RESPONSE",
    message: "Control returned invalid analysis data.",
    retryable: false,
  });
}

function object(value: unknown): Record<string, unknown> {
  if (value && typeof value === "object" && !Array.isArray(value)) {
    return value as Record<string, unknown>;
  }
  throw invalid();
}

function string(value: unknown) {
  if (typeof value !== "string") throw invalid();
  return value;
}

function integer(value: unknown) {
  if (typeof value !== "number" || !Number.isSafeInteger(value) || value < 0)
    throw invalid();
  return value;
}

function nullable<T>(value: unknown, parse: (value: unknown) => T) {
  return value === null ? null : parse(value);
}

function array<T>(value: unknown, parse: (value: unknown) => T) {
  if (!Array.isArray(value)) throw invalid();
  return value.map(parse);
}

function choice<T extends string>(value: unknown, values: readonly T[]): T {
  const parsed = values.find((item) => item === value);
  if (!parsed) throw invalid();
  return parsed;
}

function optionalString(value: unknown) {
  return value === undefined ? undefined : string(value);
}

function parseField(value: unknown): AnalysisField {
  const data = object(value);
  if (typeof data.nullable !== "boolean") throw invalid();
  return {
    field_id: string(data.field_id),
    api_name: string(data.api_name),
    display_name: string(data.display_name),
    description: nullable(data.description, string),
    display_order: integer(data.display_order),
    type: choice(data.type, analysisFieldTypes),
    nullable: data.nullable,
    recommendation_reason: nullable(data.recommendation_reason ?? null, string),
  };
}

function parseDetail(value: unknown): DetailNavigation {
  const data = object(value);
  const access = object(data.access);
  const open = object(data.open);
  const back = object(data.return);
  return {
    access: {
      method: choice(access.method, ["BROWSER"]),
      wait_selector: string(access.wait_selector),
    },
    open: {
      type: choice(open.type, ["LINK", "CLICK"]),
      target: choice(open.target, ["CURRENT_TAB", "NEW_TAB", "MODAL"]),
      selector: string(open.selector),
      url_attribute: optionalString(open.url_attribute),
    },
    return: {
      type: choice(back.type, ["HISTORY_BACK", "CLOSE_TAB", "CLOSE"]),
      wait_selector: string(back.wait_selector),
      selector: optionalString(back.selector),
    },
  };
}

function parseConnector(value: unknown): FieldConnector {
  const data = object(value);
  const extract = data.extract == null ? null : object(data.extract);
  if (extract && extract.type !== "TEXT" && extract.type !== "ATTRIBUTE")
    throw invalid();
  return {
    field_id: string(data.field_id),
    location: choice(data.location, ["LIST", "DETAIL", "ABSENT"]),
    selector: nullable(data.selector ?? null, string),
    extract: extract
      ? extract.type === "TEXT"
        ? { type: "TEXT", attribute: null }
        : { type: "ATTRIBUTE", attribute: string(extract.attribute) }
      : null,
    parser:
      data.parser == null ? null : { code: string(object(data.parser).code) },
    detail_navigation: nullable(data.detail_navigation ?? null, parseDetail),
  };
}

function parsePagination(value: unknown): Pagination {
  const data = object(value);
  return {
    type: choice(data.type, [
      "NONE",
      "NEXT_LINK",
      "URL_TEMPLATE",
      "CLICK_NEXT",
      "LOAD_MORE",
      "SCROLL",
    ]),
    selector: optionalString(data.selector ?? undefined),
    url_attribute: optionalString(data.url_attribute ?? undefined),
    wait_selector: optionalString(data.wait_selector ?? undefined),
    url_template: optionalString(data.url_template),
    scroll_container_selector: optionalString(
      data.scroll_container_selector ?? undefined,
    ),
    start:
      data.start === undefined
        ? undefined
        : (() => {
            if (
              typeof data.start !== "number" ||
              !Number.isSafeInteger(data.start)
            )
              throw invalid();
            return data.start;
          })(),
    step: data.step === undefined ? undefined : integer(data.step),
  };
}

function parseNavigation(value: unknown): ListNavigation {
  const data = object(value);
  const access = object(data.list_access);
  return {
    list_url: string(data.list_url),
    item_selector: string(data.item_selector),
    list_access: {
      method: choice(access.method, ["HTTP", "BROWSER"]),
      wait_selector: nullable(access.wait_selector ?? null, string),
    },
    initial_actions: array(data.initial_actions, (value) => {
      const item = object(value);
      return {
        type: choice(item.type, ["CLICK"]),
        selector: string(item.selector),
        wait_selector: string(item.wait_selector),
      };
    }),
    pagination: parsePagination(data.pagination),
  };
}

function parseRule(value: unknown): SourceRule {
  const data = object(value);
  return {
    project_source_id: string(data.project_source_id),
    connector_revision: integer(data.connector_revision),
    navigation: parseNavigation(data.navigation),
    field_connectors: array(data.field_connectors, parseConnector),
  };
}

function parseCandidate(value: unknown): Candidate {
  const data = object(value);
  return {
    fields: array(data.fields, parseField),
    source_rules: array(data.source_rules, parseRule),
    excluded_project_source_ids: array(
      data.excluded_project_source_ids,
      string,
    ),
  };
}

function parseError(value: unknown): AnalysisError {
  const data = object(value);
  return {
    code: string(data.code),
    message: optionalString(data.message),
    stage: optionalString(data.stage),
  };
}

function parseSampleField(value: unknown): SampleField {
  const data = object(value);
  const normalized = data.value;
  if (
    normalized !== null &&
    typeof normalized !== "string" &&
    typeof normalized !== "number" &&
    typeof normalized !== "boolean"
  )
    throw invalid();
  const status = choice(data.status, ["SUCCESS", "ABSENT", "FAILED"]);
  const error = nullable(data.error, parseError);
  if ((status === "FAILED") !== (error !== null)) throw invalid();
  return {
    field_id: string(data.field_id),
    raw_values: array(data.raw_values, string),
    match_count: nullable(data.match_count, integer),
    value: normalized,
    status,
    error,
    failure_expires_at: nullable(data.failure_expires_at, string),
  };
}

function parseSample(value: unknown): AnalysisSample {
  const data = object(value);
  return {
    sample_index: integer(data.sample_index),
    source_url: nullable(data.source_url, string),
    fields: array(data.fields, parseSampleField),
  };
}

function parseSource(value: unknown): AnalysisSource {
  const data = object(value);
  return {
    project_source_id: string(data.project_source_id),
    status: string(data.status),
    validation_revision: nullable(data.validation_revision, integer),
    sample_revision: nullable(data.sample_revision, integer),
    samples: array(data.samples, parseSample),
    error: nullable(data.error, parseError),
  };
}

export async function loadPublishedSamples(
  client: AxiosInstance,
  projectId: string,
  version: number,
  signal?: AbortSignal,
) {
  const { data } = await client.get<unknown>(
    `/api/projects/${encodeURIComponent(projectId)}/v${version}/records`,
    { signal, params: { limit: 3 } },
  );
  const response = object(data);
  if (object(response.meta).schema_version !== version) throw invalid();
  return array(response.data, object);
}

function parseAnalysis(value: unknown): AnalysisSnapshot {
  const data = object(value);
  const sampleCount = nullable(
    data.recommendation_sample_count ?? null,
    integer,
  );
  if (sampleCount !== null && sampleCount > 50) throw invalid();
  return {
    analysis_id: string(data.analysis_id),
    recommendation_sample_count: sampleCount,
    status: choice(data.status, ["RUNNING", "READY", "FAILED", "CANCELLED"]),
    candidate_revision: integer(data.candidate_revision),
    validation_status: nullable(data.validation_status, string),
    candidate: nullable(data.candidate, parseCandidate),
    sources: array(data.sources, parseSource),
  };
}

export async function loadActiveSchema(
  client: AxiosInstance,
  projectId: string,
  signal?: AbortSignal,
): Promise<ActiveSchema | null> {
  const project = `/control/v1/projects/${encodeURIComponent(projectId)}`;
  try {
    const { data } = await client.get<unknown>(`${project}/schema`, {
      signal,
    });
    const body = object(data);
    return {
      schema_version: integer(body.schema_version),
      fields: array(body.fields, (value) => {
        const item = object(value);
        if (typeof item.nullable !== "boolean") throw invalid();
        return {
          field_id: string(item.field_id),
          display_name: string(item.display_name),
          api_name: string(item.api_name),
          type: choice(item.type, analysisFieldTypes),
          nullable: item.nullable,
          description:
            item.description === undefined
              ? undefined
              : nullable(item.description, string),
          display_order:
            item.display_order == null ? null : integer(item.display_order),
        };
      }),
    };
  } catch (error) {
    if (error instanceof ApiError && error.status === 404) return null;
    throw error;
  }
}

export function createAnalysisService(
  client: AxiosInstance,
  projectId: string,
  analysisId: string,
) {
  const project = `/control/v1/projects/${encodeURIComponent(projectId)}`;
  const path = `${project}/analyses/${encodeURIComponent(analysisId)}`;
  return {
    async get(signal?: AbortSignal) {
      const { data } = await client.get<unknown>(path, { signal });
      const value = parseAnalysis(data);
      if (value.analysis_id !== analysisId) throw invalid();
      return value;
    },
    async save(revision: number, changes: CandidateChanges) {
      const response = await client.patch<unknown>(`${path}/candidate`, {
        expected_revision: revision,
        ...changes,
      });
      if (response.status !== 200 && response.status !== 202) throw invalid();
      const data = object(response.data);
      const validation = response.status === 200 ? "PASSED" : "PENDING";
      if (
        data.analysis_id !== analysisId ||
        data.validation_status !== validation
      )
        throw invalid();
      return { revision: integer(data.candidate_revision), validation };
    },
    async approve(revision: number) {
      const response = await client.post<unknown>(`${path}/approve`, {
        candidate_revision: revision,
      });
      if (response.status !== 202) throw invalid();
      return string(object(response.data).job_id);
    },
    async retry(sourceId: string) {
      const response = await client.post<unknown>(
        `${path}/sources/${encodeURIComponent(sourceId)}/retry`,
      );
      if (response.status !== 202) throw invalid();
      return string(object(response.data).job_id);
    },
    async cancel(revision: number) {
      const response = await client.post(`${path}/cancel`, {
        expected_revision: revision,
      });
      if (response.status !== 204) throw invalid();
    },
    activeSchema: (signal?: AbortSignal) =>
      loadActiveSchema(client, projectId, signal),
    async jobStatus(jobId: string, signal?: AbortSignal) {
      const { data } = await client.get<unknown>(
        `/control/v1/jobs/${encodeURIComponent(jobId)}`,
        {
          params: { project_id: projectId },
          signal,
        },
      );
      const body = object(data);
      if (body.job_id !== jobId) throw invalid();
      return string(body.status);
    },
  };
}
