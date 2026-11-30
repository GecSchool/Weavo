import { formatScalarValue } from "@/shared/model/formatScalarValue";
import { analysisIssueText } from "../model/analysisFeedback";
import { Button } from "@/shared/components/ui/Button";
import { Table } from "@/shared/components/ui/Table";
import { sampleConnectorSelection } from "../model/analysisReviewData";
import type {
  AnalysisField,
  AnalysisSample,
  SourceRule,
} from "../types/analysis";
import type { ConnectorSelection } from "../types/analysisEditor";
import { muted } from "./reviewStyles";
import { SourceName } from "./SourceName";

export function SampleCard({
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
                    ? field.raw_values.map(formatScalarValue).join("\n")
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
                      : formatScalarValue(field.value)}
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
