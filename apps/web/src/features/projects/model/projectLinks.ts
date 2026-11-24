export type DashboardView = {
  jobId?: string;
  sourceId?: string;
  analysisId?: string;
};

export function analysisHref(projectId: string, analysisId: string) {
  return `/projects/${encodeURIComponent(projectId)}/analyses/${encodeURIComponent(analysisId)}`;
}

export function dashboardHref(projectId: string, view: DashboardView = {}) {
  const params = new URLSearchParams();
  if (view.jobId) params.set("job", view.jobId);
  if (view.sourceId) params.set("source", view.sourceId);
  if (view.analysisId) params.set("analysis", view.analysisId);
  const query = params.toString();
  return `/projects/${encodeURIComponent(projectId)}${query ? `?${query}` : ""}`;
}
