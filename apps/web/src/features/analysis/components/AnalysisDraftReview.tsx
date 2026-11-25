"use client";

import { ProjectWorkspace } from "@/features/projects/components/ProjectWorkspace";
import { RefreshNotice } from "@/shared/components/RefreshNotice";
import {
  Alert,
  AlertDescription,
  AlertTitle,
} from "@/shared/components/ui/Alert";
import { Spinner } from "@/shared/components/ui/Spinner";
import { Button } from "@/shared/components/ui/Button";
import { reviewSteps } from "../model/useAnalysisReview";
import { AnalysisEditor } from "./AnalysisEditor";
import { ApprovalSection } from "./ApprovalSection";
import { CollectionRulesSection } from "./CollectionRulesSection";
import { CommonFieldsSection } from "./CommonFieldsSection";
import { SamplesSection } from "./SamplesSection";
import { SourcesSection } from "./SourcesSection";
import { CandidateIssueList } from "./CandidateIssueList";
import { SourceDraftChanges } from "./SourceDraftChanges";
import { muted } from "./reviewStyles";
import { workspaceTitle } from "@/shared/components/workspaceStyles";

import { useEffect, useRef, type ReactNode } from "react";
import { useAnalysisReviewContext } from "../model/analysisReviewContext";
import { AnalysisConfirmationDialog } from "./AnalysisConfirmationDialog";

export function AnalysisDraftReview({ children }: { children?: ReactNode }) {
  const {
    projectId,
    manageSources,
    selectedSource,
    viewerName,
    viewerFailed,
    review,
    editor,
    closeEditor,
    confirmation,
    sourceUrl,
    setSourceUrl,
    unsaved,
    selectStep,
    snapshot,
    project,
    name,
    candidate,
    refreshUnavailable,
    fields,
    sources,
    active,
    sampleCount,
    pending,
    editBlocked,
    impactSourceIds,
    removalImpact,
    canApprove,
    showStatus,
    save,
    selectEditor,
    addField,
    editField,
    retrySource,
    changeSource,
    canChangeSources,
    retryAccount,
    retryProject,
    retrySchema,
    beginConfirmation,
  } = useAnalysisReviewContext();

  const steps = useRef<HTMLDivElement>(null);
  useEffect(() => {
    const strip = steps.current;
    const selected = strip?.querySelector('[aria-current="step"]');
    if (!strip || !selected) return;

    const keepSelectedVisible = () => {
      const bounds = strip.getBoundingClientRect();
      const current = selected.getBoundingClientRect();
      if (current.left < bounds.left) {
        strip.scrollLeft += Math.floor(current.left - bounds.left);
      } else if (current.right > bounds.right) {
        strip.scrollLeft += Math.ceil(current.right - bounds.right);
      }
    };

    keepSelectedVisible();
    if (typeof ResizeObserver === "undefined") return;
    const observer = new ResizeObserver(keepSelectedVisible);
    observer.observe(strip);
    observer.observe(selected);
    return () => observer.disconnect();
  }, [review.step, candidate, showStatus]);

  if (showStatus || !snapshot) return null;
  const announceValidation = pending && review.step !== 3;
  const settingsDraft = !!active || manageSources || removalImpact.removalOnly;
  const title =
    snapshot.status === "FAILED"
      ? "Analysis needs review"
      : settingsDraft
        ? "Edit collection settings"
        : "Review analysis";
  const draftRefreshNotice = refreshUnavailable ? (
    <RefreshNotice
      title="Couldn’t refresh the draft"
      description="Reload the draft before saving or approving changes."
      action="Reload draft"
      refresh={review.reloadAnalysis}
      refreshing={review.draftRefreshing}
    />
  ) : null;
  const projectRefreshNotice = review.projectFailed ? (
    <RefreshNotice
      title="Couldn’t confirm the current draft"
      description="Reload the project status before saving or approving changes."
      action="Reload project"
      refresh={retryProject}
      refreshing={review.projectRefreshing}
    />
  ) : null;
  const refreshNotices =
    draftRefreshNotice || projectRefreshNotice ? (
      <div className="grid gap-3">
        {draftRefreshNotice}
        {projectRefreshNotice}
      </div>
    ) : null;

  const inlineEditor = Boolean(settingsDraft && editor?.type === "field");
  const editorPanel =
    editor && candidate ? (
      <AnalysisEditor
        selected={editor}
        inline={inlineEditor}
        candidate={candidate}
        sources={snapshot.sources}
        revision={snapshot.candidate_revision}
        blocked={editBlocked}
        saving={review.saving}
        serverError={review.saveError}
        issues={review.issues}
        refreshNotice={refreshNotices}
        onClose={closeEditor}
        onSave={(revision, changes) => save(changes, revision)}
      />
    ) : null;
  return (
    <ProjectWorkspace
      projectId={projectId}
      name={name}
      section="Collection settings"
      viewer={viewerName}
      onNavigate={unsaved.onNavigate}
    >
      <div className="grid min-w-0 max-w-workspace-content gap-8">
        {!editor && !confirmation && refreshNotices}
        <div className="grid gap-2">
          <p className="m-0 text-body-xs-relaxed text-muted-foreground">
            {settingsDraft
              ? "COLLECTION SETTINGS / CHANGE DRAFT"
              : "ANALYSIS / DRAFT"}
          </p>
          <h1 className={workspaceTitle}>{title}</h1>
          {children}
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
              Active API v{active.schema_version}
            </span>
          )}
        </div>
        {review.notice && (
          <p className={muted} role={review.hasError ? "alert" : "status"}>
            {review.notice}
          </p>
        )}
        {!editor && <CandidateIssueList issues={review.issues} />}
        {!review.receiptReady &&
          (viewerFailed ? (
            <div className="grid justify-items-start gap-2">
              <p className={muted} role="alert">
                The signed-in account could not be checked.
              </p>
              <Button variant="outline" onClick={retryAccount}>
                Reload account
              </Button>
            </div>
          ) : (
            <p className={muted} role="status">
              Checking the signed-in account…
            </p>
          ))}
        {review.schemaFailed && (
          <div className="grid justify-items-start gap-2">
            <p className={muted} role="alert">
              The active configuration could not be checked.
            </p>
            <Button variant="outline" onClick={retrySchema}>
              Reload active configuration
            </Button>
          </div>
        )}
        {candidate && (
          <nav aria-label="Review steps" className="grid min-w-0 gap-2">
            <p className="m-0 text-body-xs-relaxed text-muted-foreground">
              REVIEW STEPS · You can move between steps before approval.
            </p>
            <div
              ref={steps}
              className="flex min-w-0 gap-2 overflow-x-auto p-1 -m-1 lg:grid lg:grid-cols-5"
            >
              {reviewSteps.map((label, index) => (
                <Button
                  key={label}
                  aria-current={index === review.step ? "step" : undefined}
                  variant={index === review.step ? "default" : "secondary"}
                  className="h-10 shrink-0 px-3 font-normal lg:w-full lg:whitespace-normal lg:px-2"
                  onClick={() => selectStep(index)}
                  disabled={inlineEditor}
                >
                  {index + 1} {label}
                </Button>
              ))}
            </div>
          </nav>
        )}
        {candidate && sampleCount != null && sampleCount < 10 && (
          <Alert role="status">
            <AlertTitle>Small recommendation sample</AlertTitle>
            <AlertDescription>
              The shared field recommendation used {sampleCount} of the 10
              recommended records. Review the source samples before approving.
            </AlertDescription>
          </Alert>
        )}
        {(!candidate || (review.step === 0 && !(settingsDraft && project))) && (
          <SourcesSection
            snapshot={snapshot}
            sources={sources}
            retries={review.retries}
            pendingExclusions={review.pendingExclusions}
            disabled={editBlocked}
            removalIds={impactSourceIds}
            onRetry={retrySource}
            onSave={save}
          />
        )}
        {settingsDraft && review.step === 0 && project && candidate && (
          <SourceDraftChanges
            snapshot={snapshot}
            addedSourceIds={review.addedSourceIds}
            onSave={save}
            retries={review.retries}
            retryDisabled={editBlocked}
            onRetry={retrySource}
            sources={sources}
            selectedSource={selectedSource}
            input={sourceUrl}
            setInput={setSourceUrl}
            excluded={candidate.excluded_project_source_ids}
            removed={review.requestedRemovals}
            revision={snapshot.candidate_revision}
            requestError={review.changeError}
            requestPending={review.changingSource}
            pendingChange={review.pendingChange}
            disabled={!canChangeSources}
            allowSourceChanges={manageSources}
            onChange={changeSource}
          />
        )}
        {inlineEditor && editorPanel}
        {candidate && review.step === 1 && !inlineEditor && (
          <CommonFieldsSection
            snapshot={snapshot}
            fields={fields}
            initial={!settingsDraft}
            active={active}
            disabled={editBlocked}
            onAdd={addField}
            onEdit={editField}
          />
        )}
        {candidate && review.step === 2 && (
          <CollectionRulesSection
            candidate={candidate}
            fields={fields}
            sources={sources}
            disabled={editBlocked}
            onAdd={addField}
            onEdit={selectEditor}
          />
        )}
        {candidate && review.step === 3 && (
          <SamplesSection
            snapshot={snapshot}
            fields={fields}
            sources={sources}
            validationPending={pending}
            onReviewRule={selectEditor}
            ruleEditingDisabled={editBlocked}
          />
        )}
        {candidate && review.step === 4 && (
          <ApprovalSection
            projectId={projectId}
            active={active}
            snapshot={snapshot}
            candidate={candidate}
            sources={sources}
            removalImpact={removalImpact}
            retryRemovalImpact={review.reloadAnalysis}
            canApprove={canApprove}
            saving={review.approving}
            checkingJobs={review.retryRunning}
            onReviewRule={selectEditor}
            ruleEditingDisabled={editBlocked}
            onViewRules={() => selectStep(2)}
            onApprove={() => beginConfirmation("approve")}
          />
        )}
        {!inlineEditor && (
          <footer className="flex flex-wrap justify-between gap-3">
            <div className="flex flex-wrap gap-2">
              {review.step > 0 && (
                <Button
                  variant="outline"
                  onClick={() => selectStep(review.step - 1)}
                >
                  Back · {reviewSteps[review.step - 1]}
                </Button>
              )}
              <Button
                variant="link"
                disabled={editBlocked || snapshot.candidate_revision < 1}
                onClick={() => beginConfirmation("cancel")}
              >
                Cancel draft
              </Button>
            </div>
            {candidate && review.step < 4 && (
              <Button onClick={() => selectStep(review.step + 1)}>
                Next · {reviewSteps[review.step + 1]}
              </Button>
            )}
          </footer>
        )}
      </div>
      {!inlineEditor && editorPanel}
      <AnalysisConfirmationDialog refreshNotices={refreshNotices} />
    </ProjectWorkspace>
  );
}
