import { analysisIssueText } from "../model/analysisFeedback";
import { LoadingNotice } from "@/shared/components/LoadingNotice";
import type { ProjectSource } from "@/features/projects/types/projectApi";
import { Button } from "@/shared/components/ui/Button";
import { Table } from "@/shared/components/ui/Table";
import {
  sampleConnectorSelection,
  sampleRule,
  sampleSummary,
  sampleText,
  sourceName,
} from "../model/analysisReviewData";
import type {
  AnalysisField,
  AnalysisSample,
  AnalysisSnapshot,
  SourceRule,
} from "../types/analysis";
import type { ConnectorSelection } from "../types/analysisEditor";
import { heading, muted } from "./reviewStyles";
import { SourceName } from "./SourceName";

function SampleCard({
  sample,
  fields,
  rule,
  sampleRevision,
  candidateRevision,
  ruleEditingDisabled,
  onReviewRule,
}: {
  sample: AnalysisSample;
  fields: AnalysisField[];
  rule?: SourceRule;
  sampleRevision: number | null;
  candidateRevision: number;
  ruleEditingDisabled?: boolean;
  onReviewRule?: (selection: ConnectorSelection) => void;
}) {
  return (
    <details className="rounded-md border border-solid border-border p-3">
      <summary className="cursor-pointer text-body-sm font-medium">
        Sample {sample.sample_index + 1}
      </summary>
      {sample.source_url && (
        <div className="py-2 text-body-sm">
          <SourceName label={sample.source_url} />
        </div>
      )}
      <Table variant="lined">
        <thead className="text-body-xs">
          <tr>
            <th className="font-normal">Field</th>
            <th className="font-normal">Raw text</th>
            <th className="font-normal">Value</th>
            <th className="font-normal">Status</th>
          </tr>
        </thead>
        <tbody>
          {sample.fields.map((field) => {
            const schemaField = fields.find(
              ({ field_id }) => field_id === field.field_id,
            );
            return (
              <tr key={field.field_id}>
                <td>{schemaField?.display_name ?? field.field_id}</td>
                <td className="max-w-64 whitespace-pre-wrap break-words">
                  {field.raw_values.length
                    ? field.raw_values.map(sampleText).join("\n")
                    : "—"}
                  {field.match_count !== null && (
                    <span className="block text-body-xs text-muted-foreground">
                      Matches: {field.match_count}
                    </span>
                  )}
                </td>
                <td className="max-w-64 break-words">
                  {field.status === "FAILED"
                    ? "Unavailable"
                    : field.status === "ABSENT"
                      ? "Not present"
                      : sampleText(field.value)}
                </td>
                <td>
                  {field.error ? (
                    <>
                      <p className="m-0 text-destructive">
                        {analysisIssueText(field.error)}
                      </p>
                      {field.failure_expires_at && (
                        <p className={muted}>
                          Failure evidence expires:{" "}
                          <time dateTime={field.failure_expires_at}>
                            {field.failure_expires_at}
                          </time>
                        </p>
                      )}
                      {onReviewRule && rule && schemaField && (
                        <Button
                          variant="link"
                          size="sm"
                          disabled={ruleEditingDisabled}
                          onClick={() =>
                            onReviewRule(
                              sampleConnectorSelection(
                                rule,
                                schemaField,
                                sample,
                                sampleRevision,
                                candidateRevision,
                              ),
                            )
                          }
                        >
                          Review collection rules
                        </Button>
                      )}
                    </>
                  ) : (
                    field.status
                  )}
                </td>
              </tr>
            );
          })}
        </tbody>
      </Table>
    </details>
  );
}
export function SamplesSection({
  snapshot,
  fields,
  sources,
  onReviewRule,
  validationPending = snapshot.validation_status === "PENDING",
  ruleEditingDisabled,
}: {
  snapshot: AnalysisSnapshot;
  fields: AnalysisField[];
  sources: ProjectSource[];
  validationPending?: boolean;
  onReviewRule?: (selection: ConnectorSelection) => void;
  ruleEditingDisabled?: boolean;
}) {
  const { withSamples, valid } = sampleSummary(snapshot);
  const candidate = snapshot.candidate;
  return (
    <section className="grid gap-4">
      <h2 className={heading}>Samples</h2>
      <p className={muted}>
        Check the raw and normalized values before approving this draft.
      </p>
      {validationPending && (
        <LoadingNotice>
          {snapshot.validation_status === "PENDING"
            ? "Validating your draft…"
            : "Loading the latest draft…"}
        </LoadingNotice>
      )}
      {!validationPending && valid < 10 && (
        <p className={muted}>
          There are {valid} valid samples. Review coverage before continuing.
        </p>
      )}
      {!validationPending && !withSamples.length && (
        <p className={muted}>No samples are available for this draft.</p>
      )}
      {withSamples.map((source) => {
        const id = source.project_source_id;
        const rule = sampleRule(candidate, id);
        return (
          <div key={source.project_source_id} className="grid gap-3">
            <h3 className="m-0 break-all text-body-sm font-medium">
              {sourceName(
                source.project_source_id,
                sources,
                snapshot.candidate,
              )}
            </h3>
            {validationPending && (
              <p className={muted}>
                {source.sample_revision === null
                  ? "Previous samples. Their revision is unavailable."
                  : `Samples from revision ${source.sample_revision}. Current validation is pending.`}
              </p>
            )}
            {source.samples.length > 0 && fields.length > 0 && (
              <Table variant="lined">
                <caption className="sr-only">Sample values by field</caption>
                <thead className="text-body-xs text-muted-foreground">
                  <tr>
                    <th scope="col" className="text-left font-normal">
                      Sample
                    </th>
                    {fields.map((field) => (
                      <th
                        key={field.field_id}
                        scope="col"
                        className="text-left font-normal"
                      >
                        {field.display_name}
                      </th>
                    ))}
                  </tr>
                </thead>
                <tbody>
                  {source.samples.map((sample) => (
                    <tr key={sample.sample_index}>
                      <th scope="row" className="text-left font-normal">
                        {sample.sample_index + 1}
                      </th>
                      {fields.map((field) => {
                        const value = sample.fields.find(
                          (item) => item.field_id === field.field_id,
                        );
                        return (
                          <td
                            className="max-w-64 break-words"
                            key={field.field_id}
                          >
                            {!value || value.status === "ABSENT"
                              ? "Not present"
                              : value.status === "FAILED"
                                ? "Unavailable"
                                : sampleText(value.value)}
                          </td>
                        );
                      })}
                    </tr>
                  ))}
                </tbody>
              </Table>
            )}
            {source.samples.map((sample) => (
              <SampleCard
                key={sample.sample_index}
                sample={sample}
                fields={fields}
                rule={rule}
                sampleRevision={source.sample_revision}
                candidateRevision={snapshot.candidate_revision}
                ruleEditingDisabled={ruleEditingDisabled}
                onReviewRule={onReviewRule}
              />
            ))}
          </div>
        );
      })}
    </section>
  );
}
