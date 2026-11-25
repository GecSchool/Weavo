"use client";

import {
  divider,
  muted,
  sectionTitle,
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
              <Table variant="plain">
                <thead className="text-body-xs text-muted-foreground">
                  <tr>
                    {[
                      "Source",
                      "Status",
                      "API version",
                      "Last successful result",
                    ].map((label) => (
                      <th key={label} scope="col" className="p-2 font-normal">
                        {label}
                      </th>
                    ))}
                  </tr>
                </thead>
                <tbody>
                  {info.sources.map((source) => (
                    <tr key={source.id} className={divider}>
                      <td className="break-all px-2 py-5">{source.listUrl}</td>
                      <td className="px-2 py-5">
                        <StatusText status={source.status} />
                      </td>
                      <td className="px-2 py-5">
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
                      <td className="px-2 py-5">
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
