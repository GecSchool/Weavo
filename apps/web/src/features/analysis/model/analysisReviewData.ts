import { formatScalarValue } from "@/shared/model/formatScalarValue";
import type { ProjectSource } from "@/features/projects/types/projectApi";
import type {
  AnalysisField,
  AnalysisSample,
  AnalysisSnapshot,
  AnalysisSource,
  Candidate,
  CandidateChanges,
  SampleField,
  SourceRule,
} from "../types/analysis";
import type {
  ConnectorSelection,
  EvidenceSelection,
} from "../types/analysisEditor";
import { connectorForField } from "./fieldConnectorRules";

export function sourceName(
  id: string,
  sources: ProjectSource[],
  candidate?: Candidate | null,
) {
  return (
    sources.find((source) => source.id === id)?.listUrl ||
    candidate?.source_rules.find((source) => source.project_source_id === id)
      ?.navigation.list_url ||
    id
  );
}

export function firstSample(field: AnalysisField, snapshot: AnalysisSnapshot) {
  const sample = snapshot.sources
    .flatMap((source) => source.samples)
    .flatMap((item) => item.fields)
    .find(
      (item) =>
        item.field_id === field.field_id &&
        item.status === "SUCCESS" &&
        item.value !== null,
    );
  return sample?.value === undefined ? "—" : formatScalarValue(sample.value);
}

export function sampleDisplayValue(field?: SampleField) {
  if (!field || field.status === "ABSENT") return "Not present";
  return field.status === "FAILED"
    ? "Unavailable"
    : formatScalarValue(field.value);
}

export function includedRules(candidate: Candidate) {
  return candidate.source_rules.filter(
    (rule) =>
      !candidate.excluded_project_source_ids.includes(rule.project_source_id),
  );
}

export function toggleExcludedSource(
  excluded: string[],
  id: string,
): CandidateChanges {
  return {
    excluded_project_source_ids: excluded.includes(id)
      ? excluded.filter((sourceId) => sourceId !== id)
      : [...excluded, id],
  };
}

export function sampleSummary(snapshot: AnalysisSnapshot) {
  const withSamples = snapshot.sources.filter(
    (source) => source.samples.length > 0,
  );
  const valid = withSamples.reduce(
    (total, source) =>
      total +
      source.samples.filter(
        (sample) =>
          sample.fields.length > 0 &&
          sample.fields.every((field) => field.status !== "FAILED"),
      ).length,
    0,
  );
  return { withSamples, valid };
}

export function connectorEvidence(
  source: AnalysisSource | undefined,
  fieldId: string,
  selection: EvidenceSelection | undefined,
  candidateRevision: number,
) {
  const evidence = source?.samples.flatMap((sample) => {
    const field = sample.fields.find((entry) => entry.field_id === fieldId);
    return field
      ? [{ field, url: sample.source_url, index: sample.sample_index }]
      : [];
  });
  const example = selection
    ? selection.sampleRevision === source?.sample_revision &&
      (selection.sampleRevision !== null ||
        selection.candidateRevision === candidateRevision)
      ? evidence?.find(({ index }) => index === selection.index)
      : undefined
    : (evidence?.find(({ field }) => field.status === "SUCCESS") ??
      evidence?.[0]);
  return example;
}

export function sampleRule(
  candidate: Candidate | null | undefined,
  sourceId: string,
) {
  if (candidate?.excluded_project_source_ids.includes(sourceId))
    return undefined;
  return candidate?.source_rules.find(
    ({ project_source_id }) => project_source_id === sourceId,
  );
}

export function sampleConnectorSelection(
  rule: SourceRule,
  schemaField: AnalysisField,
  sample: AnalysisSample,
  sampleRevision: number | null,
  candidateRevision: number,
): ConnectorSelection {
  return {
    type: "connector",
    sourceId: rule.project_source_id,
    fieldName: schemaField.display_name,
    connector: connectorForField(rule, schemaField.field_id),
    evidence: { index: sample.sample_index, sampleRevision, candidateRevision },
  };
}
