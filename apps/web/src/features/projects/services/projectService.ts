import { isHttpStatus } from "@/shared/model/apiFailure";
import type { AxiosInstance } from "axios";
import type {
  ProjectDetails,
  ProjectListItem,
  ProjectService,
} from "../types/projectApi";

import {
  asRecord,
  asString,
  invalidProjectResponse,
  listOf,
  nullableString,
} from "./projectResponseValues";
import { projectSource } from "./projectSourceResponse";
import { readActiveSchema } from "./activeSchemaResponse";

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
    async update(id, changes) {
      const { data } = await client.patch<unknown>(pathFor(id), {
        name: changes.name,
        email_enabled: changes.emailEnabled,
      });
      return projectDetails(data, id);
    },
    async remove(id) {
      const response = await client.delete<unknown>(pathFor(id), {
        params: { confirm: true },
      });
      if (response.status !== 202) throw invalidProjectResponse();
      return { jobId: asString(asRecord(response.data).job_id) };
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
