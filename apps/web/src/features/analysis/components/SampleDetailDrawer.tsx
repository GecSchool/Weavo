import { formatScalarValue } from "@/shared/model/formatScalarValue";
import { Button } from "@/shared/components/ui/Button";
import { Drawer } from "@/shared/components/ui/Drawer";
import { analysisIssueText } from "../model/analysisFeedback";
import { sampleDisplayValue } from "../model/analysisReviewData";
import type { AnalysisSample, SampleField } from "../types/analysis";
import { SourceName } from "./SourceName";

export function SampleDetailDrawer({
  sample,
  sourceLabel,
  field,
  fieldLabel,
  close,
  open,
  onExitComplete,
  reviewRule,
  ruleEditingDisabled,
}: {
  sample: AnalysisSample;
  sourceLabel: string;
  field: SampleField;
  fieldLabel: string;
  close: () => void;
  open: boolean;
  onExitComplete: () => void;
  reviewRule?: () => void;
  ruleEditingDisabled?: boolean;
}) {
  return (
    <Drawer
      open={open}
      onExitComplete={onExitComplete}
      title={`Sample ${sample.sample_index + 1}`}
      onOpenChange={(open) => {
        if (!open) close();
      }}
    >
      <div className="mt-6 grid min-w-0 gap-5 text-body-sm">
        <SourceName label={sample.source_url ?? sourceLabel} />
        <section className="grid min-w-0 gap-3 border-0 border-t border-solid border-border pt-4">
          <h3 className="m-0 wrap-anywhere text-label-sm">{fieldLabel}</h3>
          <dl className="m-0 grid min-w-0 gap-3">
            <div>
              <dt className="text-body-xs text-muted-foreground">Raw text</dt>
              <dd className="m-0 whitespace-pre-wrap wrap-anywhere">
                {field.raw_values.length
                  ? field.raw_values.map(formatScalarValue).join("\n")
                  : "—"}
              </dd>
              {field.match_count !== null && (
                <dd className="m-0 text-body-xs text-muted-foreground">
                  Matches: {field.match_count}
                </dd>
              )}
            </div>
            <div>
              <dt className="text-body-xs text-muted-foreground">Value</dt>
              <dd className="m-0 wrap-anywhere">{sampleDisplayValue(field)}</dd>
            </div>
          </dl>
          <div className="grid justify-items-start gap-2">
            <p className="m-0 text-destructive">
              {analysisIssueText(field.error) ??
                "The field could not be validated."}
            </p>
            {field.failure_expires_at && (
              <p className="m-0 text-body-xs text-muted-foreground">
                Failure evidence expires:{" "}
                <time dateTime={field.failure_expires_at}>
                  {field.failure_expires_at}
                </time>
              </p>
            )}
            {reviewRule && (
              <Button
                variant="link"
                size="sm"
                className="px-0"
                disabled={ruleEditingDisabled}
                onClick={reviewRule}
              >
                Review rule
              </Button>
            )}
          </div>
        </section>
      </div>
    </Drawer>
  );
}
