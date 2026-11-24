import { analysisIssueText } from "../model/analysisFeedback";
import { type AnalysisSource, type SampleField } from "../types/analysis";

import type { EvidenceSelection } from "../types/analysisEditor";

import { connectorEvidence } from "../model/analysisReviewData";

export function ConnectorEvidence({
  source,
  fieldId,
  selection,
  candidateRevision,
}: {
  source?: AnalysisSource;
  fieldId: string;
  selection?: EvidenceSelection;
  candidateRevision: number;
}) {
  const example = connectorEvidence(
    source,
    fieldId,
    selection,
    candidateRevision,
  );
  const sampleRevision = selection
    ? selection.sampleRevision
    : source?.sample_revision;
  const caption = [
    selection
      ? `Validation sample ${selection.index + 1}`
      : "Validation sample",
    sampleRevision == null ? undefined : `revision ${sampleRevision}`,
  ]
    .filter(Boolean)
    .join(" · ");
  const displayValue = (value: SampleField["value"]) =>
    value === null ? "null" : value === "" ? '""' : String(value);
  const raw = example?.field.raw_values.map(displayValue).join("\n");
  const value = example ? displayValue(example.field.value) : undefined;
  return (
    <section className="grid gap-1" aria-label="Rule validation sample">
      <h3 className="m-0 text-body-xs font-medium text-muted-foreground">
        {caption}
        {example && example.field.match_count !== null
          ? ` · ${example.field.match_count} ${example.field.match_count === 1 ? "match" : "matches"}`
          : ""}
      </h3>
      {!example ? (
        <p className="m-0 text-body-sm">
          {selection
            ? "This sample is no longer available in the current validation results."
            : "No validation sample is available."}
        </p>
      ) : (
        <>
          {raw && (
            <p className="m-0 whitespace-pre-wrap break-words text-body-sm">
              {raw}
            </p>
          )}
          {example.field.status === "SUCCESS" && value !== raw && (
            <p className="m-0 break-words text-body-sm">Result: {value}</p>
          )}
          {example.field.status === "ABSENT" && (
            <p className="m-0 text-body-sm">Not present in this source.</p>
          )}
          {example.field.status === "FAILED" && (
            <p className="m-0 break-words text-body-sm text-destructive">
              {analysisIssueText(example.field.error) ??
                example.field.error?.code ??
                "Extraction failed for this sample."}
            </p>
          )}
          {example.field.failure_expires_at && (
            <p className="m-0 text-body-xs text-muted-foreground">
              Failure evidence expires:{" "}
              <time dateTime={example.field.failure_expires_at}>
                {example.field.failure_expires_at}
              </time>
            </p>
          )}
          {example.url && (
            <p className="m-0 break-all text-body-xs text-muted-foreground">
              {example.url}
            </p>
          )}
        </>
      )}
    </section>
  );
}
