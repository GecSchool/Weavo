import { readProjectJob } from "@/features/projects/services/projectJobRequest";
import type { AxiosInstance } from "axios";
import { integer, invalid, object, string } from "./analysisResponseValues";
import { parseAnalysis } from "./analysisResponse";
import type { AnalysisDraftService, CandidateChanges } from "../types/analysis";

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
      const body = await readProjectJob(
        client,
        projectId,
        jobId,
        invalid,
        signal,
      );
      return string(body.status);
    },
  };
}
