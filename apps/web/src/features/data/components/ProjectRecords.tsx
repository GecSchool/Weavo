"use client";

import { muted, sectionTitle } from "@/shared/components/workspaceStyles";
import { LoadingTable } from "@/shared/components/LoadingTable";
import { RetryNotice } from "@/shared/components/RetryNotice";
import { useProjectDataset } from "../model/useProjectDataset";
import { PublishedRecords } from "./PublishedRecords";

export function ProjectRecords({ projectId }: { projectId: string }) {
  const {
    project,
    schema,
    metadataFailed,
    canShowConfirmedView,
    retryMetadata,
    refreshSchema,
  } = useProjectDataset(projectId);
  return metadataFailed && !canShowConfirmedView ? (
    <RetryNotice
      text="We couldn’t load the project’s active schema."
      retry={retryMetadata}
    />
  ) : project.isPending || schema.isPending ? (
    <LoadingTable label="Loading project data…" columns={4} />
  ) : !schema.data ? (
    <section className="grid gap-2">
      <h2 className={sectionTitle}>Waiting for first publication</h2>
      <p className={muted}>
        Records appear after the first successful collection and processing.
      </p>
    </section>
  ) : (
    <PublishedRecords
      key={schema.data.schema_version}
      projectId={projectId}
      schema={schema.data}
      project={project.data}
      refreshSchema={refreshSchema}
      metadataNotice={
        canShowConfirmedView && (
          <RetryNotice
            text="We couldn’t refresh the project’s active schema. Showing the last confirmed data view."
            retry={retryMetadata}
          />
        )
      }
    />
  );
}
