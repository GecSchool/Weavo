import { useState } from "react";
import {
  connectorChange,
  connectorForField,
  fieldChange,
  reapplyCommonField,
  reapplyFieldConnector,
  reapplyListNavigation,
  sameDraftValue,
  validateConnector,
  validateField,
  validateListNavigation,
} from "../model/analysisRules";
import {
  type Candidate,
  type CandidateChanges,
  type FieldConnector,
} from "../types/analysis";
import type { EditorSelection } from "../types/analysisEditor";

export function useAnalysisEditor({
  selected,
  candidate,
  revision,
  blocked,
  saving,
  onClose,
  onSave,
}: {
  selected: EditorSelection;
  candidate: Candidate;
  revision: number;
  blocked: boolean;
  saving: boolean;
  onClose: () => void;
  onSave: (revision: number, changes: CandidateChanges) => void;
}) {
  const [base, setBase] = useState(revision);
  const [baseline, setBaseline] = useState(selected);
  const [message, setMessage] = useState<string>();
  const [field, setField] = useState(
    selected.type === "field" ? selected.field : undefined,
  );
  const [connector, setConnector] = useState(
    selected.type === "connector" ? selected.connector : undefined,
  );
  const [navigation, setNavigation] = useState(
    selected.type === "navigation" ? selected.rule.navigation : undefined,
  );
  const dirty =
    baseline.type === "field"
      ? !sameDraftValue(field, baseline.field)
      : baseline.type === "connector"
        ? !sameDraftValue(connector, baseline.connector)
        : !sameDraftValue(navigation, baseline.rule.navigation);
  const latestField =
    selected.type === "field" && selected.existing
      ? candidate.fields.find(
          ({ field_id }) => field_id === selected.field.field_id,
        )
      : undefined;
  const sourceId =
    selected.type === "navigation"
      ? selected.rule.project_source_id
      : selected.type === "connector"
        ? selected.sourceId
        : undefined;
  const latestRule = candidate.source_rules.find(
    ({ project_source_id }) =>
      project_source_id === sourceId &&
      !candidate.excluded_project_source_ids.includes(project_source_id),
  );
  const latestConnector: FieldConnector | undefined =
    selected.type === "connector" &&
    latestRule &&
    candidate.fields.some(
      ({ field_id }) => field_id === selected.connector.field_id,
    )
      ? connectorForField(latestRule, selected.connector.field_id)
      : undefined;
  const targetMissing =
    selected.type === "field"
      ? selected.existing && !latestField
      : selected.type === "navigation"
        ? !latestRule
        : !latestConnector;
  const preventSave = blocked || targetMissing;

  function reapplyEdits() {
    if (preventSave || saving) return;
    if (baseline.type === "field" && field && latestField) {
      setField(reapplyCommonField(baseline.field, field, latestField));
      setBaseline({ ...baseline, field: latestField });
    } else if (baseline.type === "connector" && connector && latestConnector) {
      const reapplied = reapplyFieldConnector(
        baseline.connector,
        connector,
        latestConnector,
      );
      if (!reapplied) {
        setMessage(
          "The collection location or detail action changed. Review the latest settings before applying these edits.",
        );
        return;
      }
      setConnector(reapplied);
      setBaseline({ ...baseline, connector: latestConnector });
    } else if (baseline.type === "navigation" && navigation && latestRule) {
      const reapplied = reapplyListNavigation(
        baseline.rule.navigation,
        navigation,
        latestRule.navigation,
      );
      if (!reapplied) {
        setMessage(
          "The navigation method changed. Review the latest settings before applying these edits.",
        );
        return;
      }
      setNavigation(reapplied);
      setBaseline({ type: "navigation", rule: latestRule });
    }
    setMessage(undefined);
    setBase(revision);
  }

  function persist(change: CandidateChanges) {
    if (!preventSave && !saving && revision === base) {
      if (!Object.keys(change).length) {
        onClose();
        return;
      }
      setMessage(undefined);
      onSave(base, change);
    }
  }

  function submit() {
    if (preventSave || saving || revision !== base) return;
    if (baseline.type === "field" && field) {
      const normalized = {
        ...field,
        api_name: field.api_name.trim(),
        display_name: field.display_name.trim(),
      };
      const error = validateField(normalized, candidate.fields);
      if (error) {
        setMessage(error);
        return;
      }
      persist(
        fieldChange(normalized, baseline.existing ? baseline.field : undefined),
      );
    } else if (selected.type === "connector" && connector) {
      const error = validateConnector(connector);
      if (error) {
        setMessage(error);
        return;
      }
      persist(connectorChange(selected.sourceId, connector));
    } else if (selected.type === "navigation" && navigation) {
      const error = validateListNavigation(navigation);
      if (error) {
        setMessage(error);
        return;
      }
      persist({
        source_rules: [
          { project_source_id: selected.rule.project_source_id, navigation },
        ],
      });
    }
  }

  return {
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
    removeField: () => {
      if (field) persist({ delete_field_ids: [field.field_id] });
    },
    submit,
  };
}
