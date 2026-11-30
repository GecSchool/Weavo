import Link from "next/link";
import { Button } from "@/shared/components/ui/Button";
import { ProjectDashboardHeading } from "./ProjectDashboardHeading";
import { UnconfirmedCollectionRequest } from "./UnconfirmedCollectionRequest";
import { projectSectionHref } from "../model/projectLinks";
import { textLink } from "./collectionStyles";

export function ProjectOverviewHeader({
  projectId,
  initialAnalysis,
  collecting,
  collect,
  failureMessage,
  collectionUnconfirmed,
  refreshActivity,
  refreshingActivity,
  noActiveSources,
}: {
  projectId?: string;
  initialAnalysis?: { pending: boolean; start: () => void };
  collecting?: boolean;
  collect?: () => void;
  failureMessage?: string;
  collectionUnconfirmed?: boolean;
  refreshActivity?: () => void;
  refreshingActivity?: boolean;
  noActiveSources?: boolean;
}) {
  return (
    <div className="grid content-start gap-2 lg:min-h-dashboard-heading">
      <ProjectDashboardHeading
        initialAnalysis={!!initialAnalysis}
        action={
          !projectId ? undefined : initialAnalysis ? (
            <Button
              disabled={initialAnalysis.pending}
              onClick={initialAnalysis.start}
            >
              {initialAnalysis.pending
                ? "Starting analysis…"
                : "Start analysis"}
            </Button>
          ) : (
            <Button disabled={collecting} onClick={() => collect?.()}>
              {collecting ? "Requesting…" : "Run collection"}
            </Button>
          )
        }
      />
      {projectId && failureMessage && (
        <div className="motion-safe:animate-fade-in">
          {collectionUnconfirmed && refreshActivity ? (
            <UnconfirmedCollectionRequest
              request="collection"
              refresh={refreshActivity}
              refreshing={!!refreshingActivity}
            />
          ) : (
            <div className="grid justify-items-start gap-1">
              <p
                role="alert"
                className="m-0 wrap-anywhere text-body-sm text-destructive"
              >
                {failureMessage}
              </p>
              {noActiveSources && (
                <Link
                  href={projectSectionHref(projectId, "settings")}
                  className={textLink}
                >
                  Manage sources
                </Link>
              )}
            </div>
          )}
        </div>
      )}
    </div>
  );
}
