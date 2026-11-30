export const projectSections = {
  dashboard: { title: "Dashboard", segment: "" },
  data: { title: "Data", segment: "data" },
  "api-access": { title: "API access", segment: "api-access" },
  "collection-settings": {
    title: "Collection settings",
    segment: "collection-settings",
  },
  settings: { title: "Project settings", segment: "settings" },
} as const;

export type ProjectSection =
  (typeof projectSections)[keyof typeof projectSections];

export function projectSectionHref(
  projectId: string,
  segment: ProjectSection["segment"] = "",
) {
  const root = `/projects/${encodeURIComponent(projectId)}`;
  return segment ? `${root}/${segment}` : root;
}

export type DashboardView = {
  jobId?: string;
  sourceId?: string;
  analysisId?: string;
};

export function readDashboardView(query: {
  job?: string | string[];
  source?: string | string[];
  analysis?: string | string[];
}): DashboardView {
  const single = (value: string | string[] | undefined) =>
    typeof value === "string" && value.trim() ? value : undefined;
  return {
    jobId: single(query.job),
    sourceId: single(query.source),
    analysisId: single(query.analysis),
  };
}

export function dashboardViewKind({ sourceId, jobId }: DashboardView) {
  return sourceId ? "source" : jobId ? "task" : "overview";
}

export function isProjectDashboardPath(pathname: string) {
  const [, area, project, ...sections] = pathname.replace(/\/$/, "").split("/");
  return (
    area === "projects" && !!project && project !== "new" && !sections.length
  );
}

export function analysisHref(projectId: string, analysisId: string) {
  return `${projectSectionHref(projectId)}/analyses/${encodeURIComponent(analysisId)}`;
}

export function dashboardHref(projectId: string, view: DashboardView = {}) {
  const params = new URLSearchParams();
  if (view.jobId) params.set("job", view.jobId);
  if (view.sourceId) params.set("source", view.sourceId);
  if (view.analysisId) params.set("analysis", view.analysisId);
  const query = params.toString();
  return `${projectSectionHref(projectId)}${query ? `?${query}` : ""}`;
}

export const projectSectionDescriptions = {
  data: "Browse the records available in this project.",
  "api-access": "Use your project data in external applications.",
  "collection-settings":
    "Review the configuration currently used by your project.",
  settings: "Manage your project, sources and notifications.",
} as const;
