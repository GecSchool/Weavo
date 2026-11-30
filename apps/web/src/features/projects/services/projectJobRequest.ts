import { isResponseObject } from "@/shared/services/responseReaders";
import type { AxiosInstance } from "axios";

export async function readProjectJob(
  client: AxiosInstance,
  projectId: string,
  jobId: string,
  invalid: () => Error,
  signal?: AbortSignal,
) {
  const { data } = await client.get<unknown>(
    `/control/v1/jobs/${encodeURIComponent(jobId)}`,
    {
      params: { project_id: projectId },
      signal,
    },
  );
  if (!isResponseObject(data) || data.job_id !== jobId) throw invalid();
  return data;
}
