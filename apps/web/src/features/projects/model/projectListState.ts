import type { ProjectListItem } from "../types/projectApi";
import { canStartInitialAnalysis } from "./projectCreation";
import { analysisHref, dashboardHref } from "./projectLinks";

type ProjectAction =
  | { kind: "link"; href: string; label: string; analysis?: boolean }
  | { kind: "start" };
export type ProjectListRow = {
  project: ProjectListItem;
  action?: ProjectAction;
};

export function projectListRow(project: ProjectListItem): ProjectListRow {
  if (project.kind !== "available") return { project };

  let action: ProjectAction;
  if (project.currentAnalysisId) {
    action = {
      kind: "link",
      href: analysisHref(project.id, project.currentAnalysisId),
      label:
        project.status === "AWAITING_APPROVAL"
          ? "Review draft"
          : "View analysis",
      analysis: true,
    };
  } else if (project.currentJobId) {
    action = {
      kind: "link",
      href: dashboardHref(project.id, { jobId: project.currentJobId }),
      label: "View current task",
    };
  } else if (canStartInitialAnalysis(project)) {
    action = { kind: "start" };
  } else {
    action = {
      kind: "link",
      href: dashboardHref(project.id),
      label:
        project.status === "NEEDS_REVIEW" ? "Review issue" : "Open project",
    };
  }
  return { project, action };
}
