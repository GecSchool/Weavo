import { Suspense } from "react";
import { ProjectDashboardRoutePending } from "@/features/projects/components/ProjectDashboardRoutePending";
import { renderAnalysisRoutePending } from "@/app/projects/analysisRoutePending";
import { LoadingNotice } from "@/shared/components/LoadingNotice";
import { ProjectRecordsPending } from "@/features/data/components/ProjectRecordsPending";
import { PageHeading } from "@/shared/components/PageHeading";
import { ProjectApiKeysPending } from "@/features/data/components/ProjectApiKeysPending";
import { ProjectApiEndpointPending } from "@/features/data/components/ProjectApiEndpointPending";
import { CollectionSettingsPending } from "@/features/projects/components/CollectionSettingsPending";
import { CreateProjectPending } from "@/features/projects/components/CreateProjectPending";
import { ProjectDashboardPending } from "@/features/projects/components/ProjectDashboardPending";
import { ProjectSettingsPending } from "@/features/projects/components/ProjectSettingsPending";
import { ProjectWorkspace } from "@/features/projects/components/ProjectWorkspace";
import {
  isProjectDashboardPath,
  projectSectionDescriptions,
  projectSections,
} from "@/features/projects/model/projectLinks";

export function ProjectRoutePending({
  pathname,
  label,
}: {
  pathname: string;
  label: string;
}) {
  const analysis = renderAnalysisRoutePending(pathname, label);
  if (analysis) return analysis;

  const [, area, project, section, extra] = pathname
    .replace(/\/$/, "")
    .split("/");
  if (area === "projects" && project === "new" && !section)
    return <CreateProjectPending label={label} />;
  if (isProjectDashboardPath(pathname))
    return (
      <Suspense fallback={<ProjectDashboardPending label={label} />}>
        <ProjectDashboardRoutePending label={label} />
      </Suspense>
    );
  if (
    area !== "projects" ||
    !project ||
    project === "new" ||
    extra ||
    !Object.hasOwn(projectSectionDescriptions, section)
  )
    return (
      <main className="p-6">
        <LoadingNotice>{label}</LoadingNotice>
      </main>
    );

  const current = section as keyof typeof projectSectionDescriptions;
  const { title } = projectSections[current];
  const description = projectSectionDescriptions[current];
  return (
    <ProjectWorkspace section={title}>
      <div
        className={`grid min-w-0 max-w-workspace-content gap-8 ${section === "settings" ? "" : "lg:pt-6"}`}
      >
        <PageHeading
          title={title}
          description={description}
          prominent={section === "collection-settings"}
        />
        {section === "data" && <ProjectRecordsPending label={label} />}
        {section === "settings" && <ProjectSettingsPending label={label} />}
        {section === "collection-settings" && (
          <CollectionSettingsPending label={label} />
        )}
        {section === "api-access" && (
          <>
            <ProjectApiEndpointPending label={label} />
            <ProjectApiKeysPending />
          </>
        )}
      </div>
    </ProjectWorkspace>
  );
}
