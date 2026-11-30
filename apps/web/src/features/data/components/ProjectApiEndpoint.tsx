"use client";

import { muted, subsectionTitle } from "@/shared/components/workspaceStyles";
import { ProjectApiEndpointPending } from "./ProjectApiEndpointPending";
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
    <ProjectApiEndpointPending label="Loading project…" />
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
        <ProjectApiEndpointPending label="Loading endpoint…" />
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
