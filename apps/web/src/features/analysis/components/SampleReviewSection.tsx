import {
  sampleReviewState,
  type SampleIssueSelection,
} from "../model/sampleIssueSelection";
import { SourceSampleTable } from "./SourceSampleTable";
import { useDialogSelection } from "@/shared/model/useDialogSelection";
import type { ProjectSource } from "@/features/projects/types/projectApi";
import { Button } from "@/shared/components/ui/Button";
import { Spinner } from "@/shared/components/ui/Spinner";
import { sourceName } from "../model/analysisReviewData";
import type { AnalysisField, AnalysisSnapshot } from "../types/analysis";
import type { ConnectorSelection } from "../types/analysisEditor";
import { heading, muted } from "./reviewStyles";
import { SampleDetailDrawer } from "./SampleDetailDrawer";

export function SampleReviewSection({
  snapshot,
  fields,
  sources,
  validationPending,
  readUnavailable,
  refreshing,
  onReload,
  onReviewRule,
  ruleEditingDisabled,
}: {
  snapshot: AnalysisSnapshot;
  fields: AnalysisField[];
  sources: ProjectSource[];
  validationPending: boolean;
  readUnavailable: boolean;
  refreshing: boolean;
  onReload: () => void;
  onReviewRule: (selection: ConnectorSelection) => void;
  ruleEditingDisabled: boolean;
}) {
  const drawer = useDialogSelection<SampleIssueSelection>();
  const candidate = snapshot.candidate;

  if (readUnavailable || validationPending) {
    const validating = snapshot.validation_status === "PENDING";
    return (
      <section
        role={readUnavailable ? "alert" : "status"}
        className="grid justify-items-start gap-2"
      >
        <h2 className={`${heading} flex items-center gap-2`}>
          {!readUnavailable && <Spinner decorative size="sm" />}
          {readUnavailable
            ? "Samples could not be loaded"
            : validating
              ? "Validating your draft"
              : "Loading the latest draft"}
        </h2>
        <p className={muted}>
          {readUnavailable
            ? "The current sample results are unavailable. Reload the draft to check again."
            : "Samples for this revision will appear when validation is complete."}
        </p>
        {readUnavailable && (
          <Button
            variant="outline"
            size="sm"
            disabled={refreshing}
            onClick={onReload}
          >
            {refreshing ? "Reloading…" : "Reload samples"}
          </Button>
        )}
      </section>
    );
  }

  const { withSamples, valid, samplesUnavailable, detail } = sampleReviewState(
    snapshot,
    fields,
    drawer.value,
  );
  const ruleSelection = detail?.ruleSelection;

  return (
    <section className="grid min-w-0 gap-5">
      <div className="grid gap-2">
        <h2 className={heading}>Samples</h2>
        {withSamples.length > 0 && fields.length > 0 && (
          <p className="m-0 text-body-xs text-muted-foreground">
            {valid} valid {valid === 1 ? "sample" : "samples"}
            {valid < 10 && " · Fewer than 10 samples are available"}
          </p>
        )}
      </div>
      {samplesUnavailable && (
        <div role="alert" className="grid justify-items-start gap-2">
          <h3 className="m-0 text-label-sm">Samples unavailable</h3>
          <p className={muted}>
            Some sample results could not be confirmed for this revision. Review
            the collection rules and check again.
          </p>
          <Button
            variant="outline"
            size="sm"
            disabled={refreshing}
            onClick={onReload}
          >
            {refreshing ? "Reloading…" : "Reload samples"}
          </Button>
        </div>
      )}
      {!samplesUnavailable && (!withSamples.length || !fields.length) && (
        <p className={muted}>No samples are available for this draft.</p>
      )}
      {fields.length > 0 &&
        withSamples.map((source) => {
          const label = sourceName(
            source.project_source_id,
            sources,
            candidate,
          );
          return (
            <SourceSampleTable
              key={source.project_source_id}
              source={source}
              label={label}
              fields={fields}
              onOpenIssue={(sampleIndex, fieldId) =>
                drawer.show({
                  sourceId: source.project_source_id,
                  sampleIndex,
                  sampleRevision: source.sample_revision,
                  candidateRevision: snapshot.candidate_revision,
                  fieldId,
                })
              }
            />
          );
        })}
      {withSamples.length > 0 && fields.length > 0 && (
        <p className="m-0 text-body-xs text-muted-foreground">
          A missing value is shown as null. Not present means the field is
          absent from that source.
        </p>
      )}
      {detail && (
        <SampleDetailDrawer
          sample={detail.sample}
          sourceLabel={sourceName(detail.sourceId, sources, candidate)}
          field={detail.field}
          fieldLabel={detail.fieldLabel}
          close={drawer.close}
          open={drawer.open}
          onExitComplete={drawer.onExitComplete}
          ruleEditingDisabled={ruleEditingDisabled}
          reviewRule={
            ruleSelection
              ? () => {
                  drawer.reset();
                  onReviewRule(ruleSelection);
                }
              : undefined
          }
        />
      )}
    </section>
  );
}
