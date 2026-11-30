"use client";

import { ProjectWorkspace } from "@/features/projects/components/ProjectWorkspace";
import { RefreshNotice } from "@/shared/components/RefreshNotice";
import {
  Alert,
  AlertDescription,
  AlertTitle,
} from "@/shared/components/ui/Alert";
import { Button } from "@/shared/components/ui/Button";
import { AnalysisReviewSteps } from "./AnalysisReviewSteps";
import { reviewSteps } from "../model/useAnalysisReview";
import { AnalysisEditor } from "./AnalysisEditor";
import { ApprovalSection } from "./ApprovalSection";
import { CollectionRuleSourceAddition } from "./CollectionRuleSourceAddition";
import { CollectionRulesSection } from "./CollectionRulesSection";
import { CommonFieldsSection } from "./CommonFieldsSection";
import { SampleReviewSection } from "./SampleReviewSection";
import { SourcesSection } from "./SourcesSection";
import { AnalysisSourcesStep } from "./AnalysisSourcesStep";
import { AnalysisSourcesPending } from "./AnalysisSourcesPending";
import { CandidateIssueList } from "./CandidateIssueList";
import { SourceDraftChanges } from "./SourceDraftChanges";
import { muted } from "./reviewStyles";
import { AnalysisDraftHeader } from "./AnalysisDraftHeader";

import type { ReactNode } from "react";
import type { useAnalysisReviewFlow } from "../model/useAnalysisReviewFlow";
import { AnalysisConfirmationDialog } from "./AnalysisConfirmationDialog";

export function AnalysisDraftReview({
  children,
  draft,
}: {
  children?: ReactNode;
  draft: Omit<
    ReturnType<typeof useAnalysisReviewFlow>,
    "showStatus" | "status"
  >;
}) {
  const {
    projectId,
    settingsDraft,
    snapshot,
    name,
    candidate,
    fields,
    active,
    smallSampleCount,
    pending,
  } = draft.document;
  const {
    step,
    sourceUrl,
    setSourceUrl,
    unsaved,
    selectStep,
    awaitingDraftKind,
  } = draft.navigation;
  const {
    initialSources,
    needsSourceReview,
    showSources,
    selectedSource,
    sources,
    impactSourceIds,
    retrySource,
    changeSource,
    canChangeSources,
    sourceAddition,
    initialSourceAddition,
    showSourceChanges,
    removedSourceIds,
  } = draft.sourceReview;
  const {
    cancelDisabled,
    draftSamplesState,
    confirmationOpen,
    removalImpact,
    canApprove,
    beginConfirmation,
    requestApproval,
    initialApproval,
  } = draft.approval;
  const {
    viewerName,
    viewerFailed,
    review,
    confirmationDialog,
    refreshUnavailable,
    retryAccount,
    retryProject,
    retrySchema,
  } = draft;
  const {
    editor,
    closeEditor,
    blocked: editBlocked,
    save,
    selectEditor,
    addField,
    editField,
  } = draft.editing;

  if (!snapshot) return null;
  const smallSampleMessage =
    smallSampleCount !== undefined
      ? `The shared field recommendation used ${smallSampleCount} of the 10 recommended records. Review the source samples before approving.`
      : undefined;
  const announceValidation = pending && step !== 3;
  const title =
    snapshot.status === "FAILED"
      ? "Analysis needs review"
      : !awaitingDraftKind && settingsDraft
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

  const fieldDrawer = editor?.type === "field";
  const editedFieldId =
    step === 1 && fieldDrawer && editor.existing
      ? editor.field.field_id
      : undefined;
  const editorPanel =
    editor && candidate ? (
      <AnalysisEditor
        selected={editor}
        fieldDrawer={fieldDrawer}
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
      <div
        className={`grid min-w-0 max-w-workspace-content ${initialSources ? "gap-6" : "gap-8"}`}
      >
        {!editor &&
          !confirmationOpen &&
          (step === 3 ? projectRefreshNotice : refreshNotices)}
        <AnalysisDraftHeader
          title={title}
          settingsDraft={settingsDraft}
          initialSources={initialSources}
          snapshot={snapshot}
          pending={pending}
          needsSourceReview={needsSourceReview}
          announceValidation={announceValidation}
          active={active}
        >
          {children}
        </AnalysisDraftHeader>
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
          <AnalysisReviewSteps
            step={step}
            furthestStep={review.furthestStep}
            freeNavigation={settingsDraft}
            onSelect={awaitingDraftKind ? undefined : selectStep}
            compact={initialSources}
          />
        )}
        <div className="analysis-review-step-content grid min-w-0 gap-[inherit]">
          <AnalysisSourcesStep
            step={step}
            pendingSources={
              awaitingDraftKind ? (
                <AnalysisSourcesPending
                  sourceKeys={snapshot.sources.map(
                    ({ project_source_id }) => project_source_id,
                  )}
                />
              ) : undefined
            }
            sourcesSection={
              showSources ? (
                <SourcesSection
                  snapshot={snapshot}
                  sources={sources}
                  retries={draft.sourceReview.retries}
                  pendingExclusions={draft.sourceReview.pendingExclusions}
                  disabled={editBlocked}
                  removalIds={impactSourceIds}
                  onRetry={retrySource}
                  onSave={save}
                />
              ) : undefined
            }
            initialSourceAddition={initialSourceAddition}
            sourceChanges={
              showSourceChanges && candidate ? (
                <SourceDraftChanges
                  snapshot={snapshot}
                  addedSourceIds={draft.sourceReview.addedSourceIds}
                  onSave={save}
                  retries={draft.sourceReview.retries}
                  retryDisabled={editBlocked}
                  onRetry={retrySource}
                  sources={sources}
                  selectedSource={selectedSource}
                  input={sourceUrl}
                  setInput={setSourceUrl}
                  excluded={candidate.excluded_project_source_ids}
                  removed={removedSourceIds}
                  revision={snapshot.candidate_revision}
                  requestError={draft.sourceReview.changeError}
                  requestPending={draft.sourceReview.changingSource}
                  pendingChange={draft.sourceReview.pendingChange}
                  disabled={!canChangeSources}
                  onChange={changeSource}
                />
              ) : undefined
            }
          />
          {candidate &&
            step !== 3 &&
            smallSampleMessage &&
            (settingsDraft || step !== 1) && (
              <Alert role="status">
                <AlertTitle>Small recommendation sample</AlertTitle>
                <AlertDescription>{smallSampleMessage}</AlertDescription>
              </Alert>
            )}
          {candidate && step === 1 && (
            <CommonFieldsSection
              snapshot={snapshot}
              fields={fields}
              selectedFieldId={editedFieldId}
              initial={!settingsDraft}
              sampleNotice={smallSampleMessage}
              active={active}
              disabled={editBlocked}
              onAdd={addField}
              onEdit={editField}
            />
          )}
          {candidate && step === 2 && (
            <CollectionRulesSection
              candidate={candidate}
              fields={fields}
              sources={sources}
              disabled={editBlocked}
              onAdd={addField}
              onEdit={selectEditor}
              sourceAddition={
                sourceAddition && (
                  <CollectionRuleSourceAddition
                    form={sourceAddition}
                    candidate={candidate}
                    analysisSources={snapshot.sources}
                    addedIds={draft.sourceReview.addedSourceIds}
                    retries={draft.sourceReview.retries}
                    onReviewSources={() => selectStep(0)}
                  />
                )
              }
            />
          )}
          {candidate && step === 3 && (
            <SampleReviewSection
              snapshot={snapshot}
              fields={fields}
              sources={sources}
              validationPending={pending}
              readUnavailable={refreshUnavailable}
              refreshing={review.draftRefreshing}
              onReload={review.reloadAnalysis}
              onReviewRule={selectEditor}
              ruleEditingDisabled={editBlocked}
            />
          )}
          {candidate && step === 4 && (
            <ApprovalSection
              projectId={projectId}
              active={active}
              snapshot={snapshot}
              candidate={candidate}
              sources={sources}
              addedSourceIds={draft.sourceReview.addedSourceIds}
              initialApproval={initialApproval}
              draftSamplesState={draftSamplesState}
              removalImpact={removalImpact}
              retryRemovalImpact={review.reloadAnalysis}
              canApprove={canApprove}
              saving={draft.approval.approving}
              checkingJobs={draft.approval.retryRunning}
              onViewRules={() => selectStep(2)}
              onApprove={requestApproval}
              onBack={() => selectStep(3)}
              onCancel={() => beginConfirmation("cancel")}
              cancelDisabled={cancelDisabled}
            />
          )}
          {(step !== 4 || !candidate) && (
            <footer className="flex flex-wrap justify-between gap-3">
              <div className="flex flex-wrap gap-2">
                {step > 0 && (
                  <Button
                    variant="outline"
                    onClick={() => selectStep(step - 1)}
                  >
                    Back · {reviewSteps[step - 1]}
                  </Button>
                )}
                <Button
                  variant="link"
                  disabled={cancelDisabled}
                  onClick={() => beginConfirmation("cancel")}
                >
                  Cancel draft
                </Button>
              </div>
              {candidate && step < 4 && (
                <Button onClick={() => selectStep(step + 1)}>
                  Next · {reviewSteps[step + 1]}
                </Button>
              )}
            </footer>
          )}
        </div>
      </div>
      {editorPanel}
      <AnalysisConfirmationDialog
        {...confirmationDialog}
        refreshNotices={refreshNotices}
      />
    </ProjectWorkspace>
  );
}
