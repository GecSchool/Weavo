import { readProjectJob } from "./projectJobRequest";
import type { AxiosInstance } from "axios";
import { ApiError } from "@/shared/types/ApiError";
import type {
  CollectionIssue,
  CollectionService,
  JobSource,
  ProjectJob,
} from "../types/collection";
import { changeKinds, changeStates } from "../types/collection";
import { parseProjectSourceMetrics } from "./projectService";

function invalid() {
  return new ApiError({
    kind: "http",
    code: "INVALID_COLLECTION_RESPONSE",
    message: "Control returned an unexpected collection response.",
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
  if (typeof value === "string" && value.trim()) return value;
  throw invalid();
}

function list<T>(value: unknown, parse: (entry: unknown) => T): T[] {
  if (!Array.isArray(value)) throw invalid();
  return value.map(parse);
}

function issue(value: unknown): CollectionIssue | null {
  if (value === null) return null;
  const body = object(value);
  return {
    code: typeof body.code === "string" ? body.code : "COLLECTION_ISSUE",
    message: typeof body.message === "string" ? body.message : undefined,
  };
}

function jobSource(value: unknown): JobSource {
  return {
    ...parseProjectSourceMetrics(value),
    issue: issue(object(value).error),
  };
}

function changeResult(value: unknown): ProjectJob["changeResult"] {
  if (value == null) return value;
  const body = object(value);
  const kind = changeKinds.find((kind) => kind === body.kind);
  const state = changeStates.find((state) => state === body.state);
  const version = body.active_schema_version;
  if (
    !kind ||
    !state ||
    typeof body.deletion_held !== "boolean" ||
    (version !== null &&
      (typeof version !== "number" ||
        !Number.isSafeInteger(version) ||
        version < 1))
  )
    throw invalid();
  return {
    kind,
    state,
    activeSchemaVersion: version,
    deletionHeld: body.deletion_held,
  };
}

function job(value: unknown): ProjectJob {
  const body = object(value);
  return {
    id: string(body.job_id),
    type: string(body.job_type),
    status: string(body.status),
    createdAt: string(body.created_at),
    sources: list(body.sources, jobSource),
    changeResult: changeResult(body.change_result),
  };
}

function projectPath(projectId: string) {
  return `/control/v1/projects/${encodeURIComponent(projectId)}`;
}

function sourcePath(projectId: string, sourceId: string) {
  return `${projectPath(projectId)}/sources/${encodeURIComponent(sourceId)}`;
}

export function createCollectionService(
  client: AxiosInstance,
): CollectionService {
  return {
    async listJobs(projectId, sourceId, signal) {
      const { data } = await client.get<unknown>(
        `${projectPath(projectId)}/jobs`,
        {
          params: sourceId ? { project_source_id: sourceId } : undefined,
          signal,
        },
      );
      return list(object(data).jobs, job);
    },
    async getJob(projectId, jobId, signal) {
      const data = await readProjectJob(
        client,
        projectId,
        jobId,
        invalid,
        signal,
      );
      const result = job(data);
      if (result.id !== jobId) throw invalid();
      return result;
    },
    async collect(projectId, sourceId) {
      const path = sourceId
        ? sourcePath(projectId, sourceId)
        : projectPath(projectId);
      const result = await client.post<unknown>(`${path}/collect`);
      if (result.status !== 202) throw invalid();
      return string(object(result.data).job_id);
    },
    async recheck(projectId, sourceId) {
      const result = await client.post<unknown>(
        `${sourcePath(projectId, sourceId)}/recheck`,
      );
      if (result.status !== 202) throw invalid();
      const body = object(result.data);
      return {
        jobId: string(body.job_id),
        analysisId: string(body.analysis_id),
      };
    },
  };
}
