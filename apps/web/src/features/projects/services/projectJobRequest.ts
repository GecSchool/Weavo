import type { AxiosInstance } from "axios";

export async function readProjectJob(
  client: AxiosInstance,
  projectId: string,
  jobId: string,
  signal?: AbortSignal,
) {
  const { data } = await client.get<unknown>(
    `/control/v1/jobs/${encodeURIComponent(jobId)}`,
    {
      params: { project_id: projectId },
      signal,
    },
  );
  return data;
}
