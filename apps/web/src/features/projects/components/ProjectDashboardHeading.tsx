import type { ReactNode } from "react";
import { PageHeading } from "@/shared/components/PageHeading";

export function ProjectDashboardHeading({
  action,
  initialAnalysis = false,
}: {
  action?: ReactNode;
  initialAnalysis?: boolean;
}) {
  return (
    <PageHeading
      prominent
      title="Dashboard"
      description={
        initialAnalysis
          ? "Start analysis to review your sources and proposed fields."
          : "Review collection status and pick up where you left off."
      }
      eyebrow={
        <p className="m-0 text-body-xs-relaxed uppercase text-muted-foreground">
          Project overview
        </p>
      }
      action={action}
    />
  );
}
