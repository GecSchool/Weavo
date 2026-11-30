"use client";

import { muted } from "@/shared/components/workspaceStyles";
import { CollectionConfigurationSection } from "./CollectionConfigurationSection";
import { CollectionSettingsPending } from "./CollectionSettingsPending";
import { CollectionSourcesTable } from "./CollectionSourcesTable";
import { RetryNotice } from "@/shared/components/RetryNotice";
import Link from "next/link";
import { Button } from "@/shared/components/ui/Button";
import { useCollectionSettings } from "../model/useCollectionSettings";
import { analysisHref } from "../model/projectLinks";
import { DraftStartNotice } from "./DraftStartNotice";
import { linkStyle } from "./collectionStyles";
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
  const hasActiveVersion = activeVersion.isSuccess && version != null;
  return (
    <>
      {project.isError ? (
        <RetryNotice
          text="We couldn’t load collection settings."
          retry={retryProject}
        />
      ) : !info ? (
        <CollectionSettingsPending
          projectId={projectId}
          label="Loading collection settings…"
        />
      ) : (
        <>
          <CollectionConfigurationSection
            activeHint={hasActiveVersion}
            status={
              hasActiveVersion &&
              version > 1 && (
                <p className={muted}>
                  API v{version} is active. Older API versions have ended.
                </p>
              )
            }
          >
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
              <CollectionSourcesTable
                sources={info.sources}
                version={version}
                versionLoading={activeVersion.isPending}
                versionUnavailable={activeVersion.isError}
              />
            ) : (
              <p className={muted}>No sources are connected yet.</p>
            )}
          </CollectionConfigurationSection>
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
