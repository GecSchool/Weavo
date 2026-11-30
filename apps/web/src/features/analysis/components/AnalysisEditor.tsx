import { useId, type ReactNode } from "react";
import { Button } from "@/shared/components/ui/Button";
import { useUnsavedChanges } from "@/shared/model/useUnsavedChanges";
import {
  type AnalysisSource,
  type Candidate,
  type CandidateChanges,
  type CandidateIssue,
} from "../types/analysis";

import { RuleIssueIds } from "./RuleIssueContext";
import { CandidateIssueList } from "./CandidateIssueList";
import type { EditorSelection } from "../types/analysisEditor";

import { useAnalysisEditor } from "../model/useAnalysisEditor";
import { EditorFrame } from "./EditorFrame";
import { LatestSavedValues } from "./LatestSavedValues";
import { ConnectorEvidence } from "./ConnectorEvidence";
import { ConnectorInputs } from "./ConnectorInputs";
import { NavigationInputs } from "./NavigationInputs";
import { CommonFieldInputs } from "./CommonFieldInputs";
type EditorProps = {
  selected: EditorSelection;
  fieldDrawer?: boolean;
  candidate: Candidate;
  sources: AnalysisSource[];
  revision: number;
  blocked: boolean;
  saving: boolean;
  serverError?: string;
  issues: CandidateIssue[];
  refreshNotice?: ReactNode;
  onClose: () => void;
  onSave: (revision: number, change: CandidateChanges) => void;
};

export function AnalysisEditor({
  selected,
  fieldDrawer,
  candidate,
  sources,
  revision,
  blocked,
  saving,
  serverError,
  issues,
  refreshNotice,
  onClose,
  onSave,
}: EditorProps) {
  const feedbackId = useId();
  const {
    base,
    message,
    field,
    setField,
    connector,
    setConnector,
    navigation,
    setNavigation,
    dirty,
    latestField,
    latestRule,
    latestConnector,
    targetMissing,
    preventSave,
    reapplyEdits,
    removeField,
    submit,
  } = useAnalysisEditor({
    selected,
    candidate,
    revision,
    blocked,
    saving,
    onClose,
    onSave,
  });
  useUnsavedChanges(dirty);
  const issuePrefix =
    selected.type === "field"
      ? "fields[0]."
      : selected.type === "connector"
        ? "source_rules[0].field_connectors[0]."
        : "source_rules[0].navigation.";
  const issueIds = new Map<string, string>();
  issues.forEach(({ path }, index) => {
    if (path.startsWith(issuePrefix)) {
      const name = path.slice(issuePrefix.length);
      const id = `${feedbackId}-${index}`;
      issueIds.set(name, [issueIds.get(name), id].filter(Boolean).join(" "));
    }
  });
  let content: ReactNode;
  let title = "Edit collection rule";
  let extra: ReactNode;
  let evidence: ReactNode;
  if (selected.type === "field" && field) {
    title = selected.existing ? "Edit common field" : "Add common field";
    content = <CommonFieldInputs field={field} setField={setField} />;
    if (selected.existing) {
      extra = (
        <Button
          variant={fieldDrawer ? "link" : "destructive"}
          className={
            fieldDrawer
              ? "px-0 text-muted-foreground hover:text-destructive"
              : undefined
          }
          disabled={preventSave || saving || base !== revision}
          onClick={removeField}
        >
          Remove from draft
        </Button>
      );
    }
  } else if (selected.type === "connector" && connector) {
    title = "Collection rule";
    const listUrl = latestRule?.navigation.list_url;
    const result = sources.find(
      (source) => source.project_source_id === selected.sourceId,
    );
    content = (
      <>
        <p className="m-0 break-words text-body-sm font-medium">
          {listUrl && <>{listUrl} / </>}
          {selected.fieldName}
        </p>
        <ConnectorInputs rule={connector} onChange={setConnector} />
      </>
    );
    evidence = (
      <ConnectorEvidence
        source={result}
        fieldId={connector.field_id}
        selection={selected.evidence}
        candidateRevision={revision}
      />
    );
  } else if (navigation) {
    title = "Edit list navigation";
    content = <NavigationInputs value={navigation} onChange={setNavigation} />;
  }
  return (
    <EditorFrame
      title={title}
      drawer={selected.type !== "field"}
      fieldDrawer={fieldDrawer}
      saveLabel={selected.type === "connector" ? "Save to draft" : "Save draft"}
      revision={base}
      current={revision}
      blocked={preventSave}
      saving={saving}
      dirty={dirty}
      error={
        targetMissing
          ? "This field or source is unavailable in the latest draft. Close the editor to review the draft."
          : message
      }
      serverError={serverError}
      refreshNotice={refreshNotice}
      validation={<CandidateIssueList id={feedbackId} issues={issues} />}
      latest={
        <LatestSavedValues
          field={latestField}
          connector={latestConnector}
          navigation={
            selected.type === "navigation" ? latestRule?.navigation : undefined
          }
        />
      }
      content={
        <RuleIssueIds.Provider value={issueIds}>
          {content}
        </RuleIssueIds.Provider>
      }
      extra={extra}
      evidence={evidence}
      onClose={onClose}
      onRebase={reapplyEdits}
      onSubmit={(event) => {
        event.preventDefault();
        submit();
      }}
    />
  );
}
