"use client";

import { Button } from "@/shared/components/ui/Button";
import { useDashboardEntry } from "../model/useDashboardEntry";
import { ProjectDashboardPending } from "./ProjectDashboardPending";
import { ProjectsHeader } from "./ProjectsHeader";

export function DashboardEntry() {
  const entry = useDashboardEntry();
  if (!entry.failed) {
    return <ProjectDashboardPending label="Opening your dashboard…" />;
  }
  return (
    <>
      <ProjectsHeader name={entry.name} />
      <main
        data-page-loading
        className="mx-auto grid w-full max-w-project-list gap-4 px-6 py-8 font-ui text-foreground"
      >
        <div className="grid justify-items-start gap-3">
          <p role="alert" className="m-0 text-body-sm">
            We couldn’t open your dashboard. Try again.
          </p>
          <Button
            variant="outline"
            onClick={entry.retry}
            disabled={entry.retrying}
          >
            {entry.retrying ? "Retrying…" : "Try again"}
          </Button>
        </div>
      </main>
    </>
  );
}
