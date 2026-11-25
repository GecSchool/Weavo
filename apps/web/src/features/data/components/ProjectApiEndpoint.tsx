"use client";

import { muted, subsectionTitle } from "@/shared/components/workspaceStyles";
import { LoadingPlaceholder } from "@/shared/components/LoadingPlaceholder";
import { Skeleton } from "@/shared/components/ui/Skeleton";
import { RetryNotice } from "@/shared/components/RetryNotice";
import { useProjectApiEndpoint } from "../model/useProjectApiEndpoint";
import { ApiGuide } from "./ApiGuide";

export function ProjectApiEndpoint({ projectId }: { projectId: string }) {
  const {
    project,
    schema,
    canShowConfirmedView,
    base,
    changing,
    retryProject,
    refreshSchema,
  } = useProjectApiEndpoint(projectId);
  return project.isError ? (
    <RetryNotice text="We couldn’t load this project." retry={retryProject} />
  ) : project.isPending ? (
    <LoadingPlaceholder label="Loading project…">
      <div className="grid gap-3">
        <Skeleton className="h-5 w-36" />
        <Skeleton className="h-12 w-full" />
      </div>
    </LoadingPlaceholder>
  ) : (
    <>
      {schema.isError && (
        <RetryNotice
          text={
            canShowConfirmedView
              ? "We couldn’t check the active API version. Showing the last confirmed endpoint."
              : "We couldn’t check the active API version."
          }
          retry={refreshSchema}
        />
      )}
      {schema.isPending ? (
        <LoadingPlaceholder label="Loading endpoint…">
          <div className="grid gap-3">
            <Skeleton className="h-5 w-36" />
            <Skeleton className="h-12 w-full" />
          </div>
        </LoadingPlaceholder>
      ) : schema.data && (!schema.isError || canShowConfirmedView) ? (
        <ApiGuide
          projectId={projectId}
          schema={schema.data}
          base={base}
          lastConfirmed={schema.isError}
          changing={changing}
        />
      ) : schema.isSuccess ? (
        <section className="grid gap-3">
          <h2 className={subsectionTitle}>Active endpoint</h2>
          <p className={muted}>
            The endpoint appears after the first successful collection and
            processing.
          </p>
        </section>
      ) : null}
    </>
  );
}
