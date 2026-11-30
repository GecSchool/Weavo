import { SampleCard } from "./SampleCard";
import { SourceSampleTable } from "./SourceSampleTable";
import { LoadingNotice } from "@/shared/components/LoadingNotice";
import type { ProjectSource } from "@/features/projects/types/projectApi";
import {
  sampleRule,
  sampleSummary,
  sourceName,
} from "../model/analysisReviewData";
import type { AnalysisField, AnalysisSnapshot } from "../types/analysis";
import type { ConnectorSelection } from "../types/analysisEditor";
import { heading, muted } from "./reviewStyles";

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
              <SourceSampleTable source={source} fields={fields} />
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
