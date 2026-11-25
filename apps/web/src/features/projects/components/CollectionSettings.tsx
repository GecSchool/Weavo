"use client";

import {
  muted,
  sectionTitle,
  sourceTable,
} from "@/shared/components/workspaceStyles";
import { readableDate } from "@/shared/model/readableDate";
import { LoadingTable } from "@/shared/components/LoadingTable";
import { Skeleton } from "@/shared/components/ui/Skeleton";
import { RetryNotice } from "@/shared/components/RetryNotice";
import { Table } from "@/shared/components/ui/Table";
import Link from "next/link";
import { Button } from "@/shared/components/ui/Button";
import { useCollectionSettings } from "../model/useCollectionSettings";
import { analysisHref } from "../model/useProjects";
import { DraftStartNotice } from "./DraftStartNotice";
import { linkStyle } from "./collectionStyles";
import { StatusText } from "./StatusText";
export function CollectionSettings({ projectId }: { projectId: string }) {
  const {
    project,
    activeVersion,
    draft,
    checkingDraft,
    draftAction,
    canOpenDraft,
    openDraft,
    retryProject,
    retryActiveVersion,
  } = useCollectionSettings(projectId);
  const info = project.data;
  const version = activeVersion.data;
  return (
    <>
      {project.isError ? (
        <RetryNotice
          text="We couldn’t load collection settings."
          retry={retryProject}
        />
      ) : !info ? (
        <LoadingTable
          label="Loading collection settings…"
          columns={[
            "Source",
            "Status",
            "API version",
            "Last successful result",
          ]}
        />
      ) : (
        <>
          <section className="grid gap-4">
            <h2 className={sectionTitle}>Current configuration</h2>
            <p className={muted}>
              {version && version > 1
                ? `The current configuration uses API v${version}. Older API versions have ended.`
                : "These settings are currently used for collection and the active API."}
            </p>
            {activeVersion.isError && (
              <RetryNotice
                text="We couldn’t check the active API version."
                retry={retryActiveVersion}
              />
            )}
            {activeVersion.isSuccess && version === null && (
              <p className={muted}>
                This project does not have a published API yet.
              </p>
            )}
            {info.sources.length ? (
              <Table variant="plain" role="table" className={sourceTable.frame}>
                <thead role="rowgroup" className={sourceTable.head}>
                  <tr role="row">
                    {[
                      "Source",
                      "Status",
                      "API version",
                      "Last successful result",
                    ].map((label, index) => (
                      <th
                        key={label}
                        role="columnheader"
                        scope="col"
                        className={`p-2 font-normal ${index === 0 ? "lg:w-2/5" : ""}`}
                      >
                        {label}
                      </th>
                    ))}
                  </tr>
                </thead>
                <tbody role="rowgroup" className={sourceTable.body}>
                  {info.sources.map((source) => (
                    <tr key={source.id} role="row" className={sourceTable.row}>
                      <td role="cell" className={sourceTable.source}>
                        {source.listUrl}
                      </td>
                      <td role="cell" className={sourceTable.cell}>
                        <span aria-hidden="true" className={sourceTable.label}>
                          Status
                        </span>
                        <StatusText status={source.status} />
                      </td>
                      <td role="cell" className={sourceTable.cell}>
                        <span aria-hidden="true" className={sourceTable.label}>
                          API version
                        </span>
                        {activeVersion.isPending ? (
                          <>
                            <span className="sr-only">
                              Loading API version…
                            </span>
                            <Skeleton className="w-12" />
                          </>
                        ) : version == null ? (
                          "—"
                        ) : (
                          `v${version}`
                        )}
                      </td>
                      <td role="cell" className={sourceTable.cell}>
                        <span aria-hidden="true" className={sourceTable.label}>
                          Last successful result
                        </span>
                        {readableDate(source.lastSuccessAt)}
                      </td>
                    </tr>
                  ))}
                </tbody>
              </Table>
            ) : (
              <p className={muted}>No sources are connected yet.</p>
            )}
            <p className={muted}>
              Changes are saved as a separate draft. The active API stays
              available while you review.
            </p>
          </section>
          <DraftStartNotice kind={draft.data?.kind} failed={draft.isError} />
          <div className="flex flex-wrap justify-between gap-3 lg:mt-workspace-inset">
            <Link
              href={`/projects/${encodeURIComponent(projectId)}`}
              className={linkStyle}
            >
              Back to dashboard
            </Link>
            {info.currentAnalysisId ? (
              <Link
                href={analysisHref(projectId, info.currentAnalysisId)}
                className={linkStyle}
              >
                Continue draft
              </Link>
            ) : (
              <Button disabled={!canOpenDraft} onClick={openDraft}>
                {checkingDraft
                  ? "Checking…"
                  : draft.isPending
                    ? "Starting…"
                    : draftAction === "check"
                      ? "Check for draft"
                      : "Start changes"}
              </Button>
            )}
          </div>
        </>
      )}
    </>
  );
}
