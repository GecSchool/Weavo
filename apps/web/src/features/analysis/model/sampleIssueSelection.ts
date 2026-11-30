import {
  includedRules,
  sampleConnectorSelection,
  sampleRule,
  sampleSummary,
} from "./analysisReviewData";
import type {
  AnalysisField,
  AnalysisSnapshot,
  AnalysisSource,
} from "../types/analysis";

export type SampleIssueSelection = {
  sourceId: string;
  sampleIndex: number;
  sampleRevision: number | null;
  candidateRevision: number;
  fieldId: string;
};

function resolveSampleIssue(
  withSamples: AnalysisSource[],
  fields: AnalysisField[],
  candidateRevision: number,
  selection?: SampleIssueSelection,
) {
  const selectedSource = withSamples.find(
    ({ project_source_id, sample_revision }) =>
      project_source_id === selection?.sourceId &&
      sample_revision === selection.sampleRevision &&
      (sample_revision !== null ||
        candidateRevision === selection.candidateRevision),
  );
  const selectedSample = selectedSource?.samples.find(
    ({ sample_index }) => sample_index === selection?.sampleIndex,
  );
  const selectedField = selectedSample?.fields.find(
    ({ field_id, status }) =>
      field_id === selection?.fieldId && status === "FAILED",
  );
  const schemaField = fields.find(
    ({ field_id }) => field_id === selection?.fieldId,
  );
  return { selectedSource, selectedSample, selectedField, schemaField };
}

export function sampleReviewState(
  snapshot: AnalysisSnapshot,
  fields: AnalysisField[],
  selection?: SampleIssueSelection,
) {
  const { withSamples, valid } = sampleSummary(snapshot);
  const candidate = snapshot.candidate;
  const validationFailed =
    snapshot.validation_status === "FAILED" ||
    snapshot.validation_status === "UNVERIFIABLE";
  const samplesUnavailable =
    validationFailed &&
    (!withSamples.length ||
      (candidate &&
        includedRules(candidate).some(
          ({ project_source_id }) =>
            !withSamples.some(
              (source) => source.project_source_id === project_source_id,
            ),
        )));

  const { selectedSource, selectedSample, selectedField, schemaField } =
    resolveSampleIssue(
      withSamples,
      fields,
      snapshot.candidate_revision,
      selection,
    );
  const rule =
    selectedSource && sampleRule(candidate, selectedSource.project_source_id);
  const detail =
    selectedSource && selectedSample && selectedField && schemaField
      ? {
          sourceId: selectedSource.project_source_id,
          sample: selectedSample,
          field: selectedField,
          fieldLabel: schemaField.display_name,
          ruleSelection:
            rule &&
            sampleConnectorSelection(
              rule,
              schemaField,
              selectedSample,
              selectedSource.sample_revision,
              snapshot.candidate_revision,
            ),
        }
      : undefined;

  return { withSamples, valid, samplesUnavailable, detail };
}
