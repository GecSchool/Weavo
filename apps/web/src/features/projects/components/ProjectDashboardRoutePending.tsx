"use client";

import { useSearchParams } from "next/navigation";
import { dashboardViewKind, readDashboardView } from "../model/projectLinks";
import { CollectionTaskPending } from "./CollectionTaskPending";
import { ProjectDashboardPending } from "./ProjectDashboardPending";
import { ProjectWorkspace } from "./ProjectWorkspace";
import { SourceCollectionPending } from "./SourceCollectionPending";

export function ProjectDashboardRoutePending({ label }: { label: string }) {
  const query = useSearchParams();
  const single = (key: string) => {
    const values = query.getAll(key);
    return values.length === 1 ? values[0] : values;
  };
  const view = dashboardViewKind(
    readDashboardView({
      source: single("source"),
      job: single("job"),
      analysis: single("analysis"),
    }),
  );
  if (view === "overview") {
    return <ProjectDashboardPending label={label} />;
  }

  return (
    <ProjectWorkspace section="Dashboard">
      <div className="max-w-workspace-content">
        {view === "source" ? (
          <SourceCollectionPending />
        ) : (
          <CollectionTaskPending />
        )}
      </div>
    </ProjectWorkspace>
  );
}
