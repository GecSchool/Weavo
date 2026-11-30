import type { ReactNode } from "react";
import type { ActiveSchema } from "@/features/projects/types/activeSchema";
import { Spinner } from "@/shared/components/ui/Spinner";
import { workspaceTitle } from "@/shared/components/workspaceStyles";
import type { AnalysisSnapshot } from "../types/analysis";
import { initialReviewIntro, muted } from "./reviewStyles";

export function AnalysisDraftHeader({
  title,
  settingsDraft,
  initialSources,
  snapshot,
  pending,
  needsSourceReview,
  announceValidation,
  active,
  children,
}: {
  title: string;
  settingsDraft: boolean;
  initialSources: boolean;
  snapshot: AnalysisSnapshot;
  pending: boolean;
  needsSourceReview: boolean;
  announceValidation: boolean;
  active: ActiveSchema | null | undefined;
  children?: ReactNode;
}) {
  return (
    <>
      <div
        className={`grid content-start gap-2 ${initialSources ? "lg:min-h-analysis-review-heading" : ""}`}
      >
        <p className="m-0 text-body-xs-relaxed text-muted-foreground">
          {settingsDraft
            ? "COLLECTION SETTINGS / CHANGE DRAFT"
            : initialSources
              ? "INITIAL ANALYSIS / DRAFT"
              : "ANALYSIS / DRAFT"}
        </p>
        <h1 className={workspaceTitle}>{title}</h1>
        {initialSources ? (
          <p className={muted}>{initialReviewIntro}</p>
        ) : (
          children
        )}
      </div>
      <div className="flex flex-wrap items-center justify-between gap-2 min-h-16 rounded-lg bg-secondary px-5 py-4 text-label-sm">
        <span
          className="inline-flex flex-wrap items-center gap-2"
          role={announceValidation ? "status" : undefined}
        >
          <span>
            Draft · Revision {snapshot.candidate_revision} ·{" "}
            {pending
              ? "Checking"
              : needsSourceReview
                ? "Needs review"
                : (snapshot.validation_status ?? snapshot.status)}
          </span>
          {announceValidation && (
            <>
              <Spinner decorative size="sm" />
              <span className="sr-only">
                {snapshot.validation_status === "PENDING"
                  ? "Validating your draft…"
                  : "Loading the latest draft…"}
              </span>
            </>
          )}
        </span>
        {active && (
          <span className="text-body-xs-relaxed font-normal text-muted-foreground">
            Active API v{active.schemaVersion}
          </span>
        )}
        {initialSources && !active && (
          <span className="text-body-xs-relaxed font-normal text-muted-foreground">
            Draft is not yet active
          </span>
        )}
      </div>
    </>
  );
}
