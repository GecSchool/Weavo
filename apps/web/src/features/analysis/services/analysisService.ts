import { readProjectJob } from "@/features/projects/services/projectJobRequest";
import type { AxiosInstance } from "axios";
import { isHttpStatus } from "@/shared/model/apiFailure";
import {
  array,
  integer,
  invalid,
  object,
  parseActiveSchema,
  parseAnalysis,
  string,
} from "./analysisResponse";
import type {
  ActiveSchema,
  AnalysisDraftService,
  CandidateChanges,
} from "../types/analysis";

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
    return parseActiveSchema(data);
  } catch (error) {
    if (isHttpStatus(error, 404)) return null;
    throw error;
  }
}

export function createAnalysisService(
  client: AxiosInstance,
  projectId: string,
  analysisId: string,
): AnalysisDraftService {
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
    async jobStatus(jobId: string, signal?: AbortSignal) {
      const data = await readProjectJob(client, projectId, jobId, signal);
      const body = object(data);
      if (body.job_id !== jobId) throw invalid();
      return string(body.status);
    },
  };
}
