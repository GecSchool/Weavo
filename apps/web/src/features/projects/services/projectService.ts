import {
  isResponseObject,
  readResponseArray,
} from "@/shared/services/responseReaders";
import { isHttpStatus } from "@/shared/model/apiFailure";
import { fieldTypes, type ActiveSchema } from "../types/activeSchema";
import type { AxiosInstance } from "axios";
import { ApiError } from "@/shared/types/ApiError";
import type {
  ProjectDetails,
  ProjectListItem,
  ProjectService,
  ProjectSource,
} from "../types/projectApi";

function invalidProjectResponse() {
  return new ApiError({
    kind: "http",
    code: "INVALID_PROJECT_RESPONSE",
    message: "Control returned an unexpected project response.",
    retryable: false,
  });
}

function asRecord(value: unknown): Record<string, unknown> {
  if (isResponseObject(value)) return value;
  throw invalidProjectResponse();
}

function asString(value: unknown) {
  if (typeof value === "string" && value.trim()) return value;
  throw invalidProjectResponse();
}

function nullableString(value: unknown) {
  return value === null ? null : asString(value);
}

function nullableCount(value: unknown) {
  if (value === null) return null;
  if (typeof value === "number" && Number.isInteger(value) && value >= 0)
    return value;
  throw invalidProjectResponse();
}

function listOf<T>(value: unknown, parse: (item: unknown) => T) {
  return readResponseArray(value, parse, invalidProjectResponse);
}

function projectItem(value: unknown): ProjectListItem {
  const body = asRecord(value);
  const id = asString(body.project_id);
  const name = asString(body.name);
  const status = asString(body.status);
  if (status === "DELETING" || status === "DELETE_FAILED") {
    return { kind: "blocked", id, name, status };
  }
  if (typeof body.email_enabled !== "boolean") throw invalidProjectResponse();
  return {
    kind: "available",
    id,
    name,
    status,
    emailEnabled: body.email_enabled,
    purpose: asString(body.purpose),
    currentAnalysisId: nullableString(body.current_analysis_id),
    currentJobId: nullableString(body.current_job_id),
    lastSuccessAt: nullableString(body.last_success_at ?? null),
  };
}

export function parseProjectSourceMetrics(
  value: unknown,
): Omit<ProjectSource, "listUrl" | "currentIssue" | "currentRecheck"> {
  const body = asRecord(value);
  return {
    id: asString(body.project_source_id),
    status: asString(body.status),
    lastSuccessAt: nullableString(body.last_success_at),
    nextScheduledAt: nullableString(body.next_scheduled_at),
    durationMs: nullableCount(body.duration_ms),
    listItemCount: nullableCount(body.list_item_count),
    normalExtractedRecordCount: nullableCount(
      body.normal_extracted_record_count,
    ),
  };
}

function currentIssue(value: unknown) {
  if (value == null) return value;
  const issue = asRecord(value);
  if (typeof issue.recheck_allowed !== "boolean")
    throw invalidProjectResponse();
  return { code: asString(issue.code), recheckAllowed: issue.recheck_allowed };
}

function currentRecheck(value: unknown) {
  if (value == null) return value;
  const receipt = asRecord(value);
  return {
    jobId: asString(receipt.job_id),
    analysisId: asString(receipt.analysis_id),
  };
}

function projectSource(value: unknown): ProjectSource {
  const body = asRecord(value);
  return {
    ...parseProjectSourceMetrics(body),
    listUrl: asString(body.list_url),
    currentIssue: currentIssue(body.current_issue),
    currentRecheck: currentRecheck(body.current_recheck),
  };
}

function projectDetails(value: unknown, id: string): ProjectDetails {
  const body = asRecord(value);
  const item = projectItem(body);
  if (item.kind === "blocked" || item.id !== id) throw invalidProjectResponse();
  return { ...item, sources: listOf(body.sources, projectSource) };
}

const projectsPath = "/control/v1/projects";

function pathFor(projectId: string) {
  return `${projectsPath}/${encodeURIComponent(projectId)}`;
}

function readActiveSchema(value: unknown): ActiveSchema {
  const body = asRecord(value);
  const version = nullableCount(body.schema_version);
  if (!version) throw invalidProjectResponse();
  return {
    schemaVersion: version,
    fields: listOf(body.fields, (value) => {
      const field = asRecord(value);
      const type = fieldTypes.find((item) => item === field.type);
      if (!type || typeof field.nullable !== "boolean")
        throw invalidProjectResponse();
      return {
        fieldId: asString(field.field_id),
        displayName: asString(field.display_name),
        apiName: asString(field.api_name),
        type,
        nullable: field.nullable,
        description:
          field.description === undefined
            ? undefined
            : nullableString(field.description),
        displayOrder: nullableCount(field.display_order ?? null),
      };
    }),
  };
}

export function createProjectService(client: AxiosInstance): ProjectService {
  return {
    async activeSchema(id, signal) {
      try {
        const { data } = await client.get<unknown>(`${pathFor(id)}/schema`, {
          signal,
        });
        return readActiveSchema(data);
      } catch (error) {
        if (isHttpStatus(error, 404)) return null;
        throw error;
      }
    },
    async list(signal) {
      const { data } = await client.get<unknown>(projectsPath, { signal });
      return listOf(asRecord(data).projects, projectItem);
    },
    async get(id, signal) {
      const { data } = await client.get<unknown>(pathFor(id), { signal });
      return projectDetails(data, id);
    },
    async create(input, requestKey) {
      const response = await client.post<unknown>(
        projectsPath,
        {
          name: input.name,
          purpose: input.purpose,
          source_urls: input.sourceUrls,
          email_enabled: input.emailEnabled,
        },
        { headers: { "Idempotency-Key": requestKey } },
      );
      if (response.status !== 201) throw invalidProjectResponse();
      return { projectId: asString(asRecord(response.data).project_id) };
    },
    async listSources(id, signal) {
      const { data } = await client.get<unknown>(`${pathFor(id)}/sources`, {
        signal,
      });
      return listOf(asRecord(data).sources, projectSource);
    },
    async getAnalysisStatus(projectId, analysisId, signal) {
      const { data } = await client.get<unknown>(
        `${pathFor(projectId)}/analyses/${encodeURIComponent(analysisId)}`,
        { signal },
      );
      const body = asRecord(data);
      const { status } = body;
      if (
        body.analysis_id !== analysisId ||
        (status !== "RUNNING" &&
          status !== "READY" &&
          status !== "FAILED" &&
          status !== "CANCELLED")
      ) {
        throw invalidProjectResponse();
      }
      return status;
    },
    async beginAnalysis(id, sourceIds, mode) {
      const response = await client.post<unknown>(`${pathFor(id)}/analyses`, {
        project_source_ids: sourceIds,
        mode,
      });
      if (response.status !== 202) throw invalidProjectResponse();
      const body = asRecord(response.data);
      return {
        analysisId: asString(body.analysis_id),
        jobId: asString(body.job_id),
      };
    },
  };
}
