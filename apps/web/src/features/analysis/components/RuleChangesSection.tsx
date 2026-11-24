import type { ProjectSource } from "@/features/projects/types/projectApi";
import { Button } from "@/shared/components/ui/Button";
import { sourceName } from "../model/analysisReviewData";
import type { AnalysisSnapshot, Candidate } from "../types/analysis";
import { muted } from "./reviewStyles";

const actions = { ADDED: "Added", UPDATED: "Updated", REMOVED: "Removed" };

export function RuleChangesSection({
  snapshot,
  candidate,
  sources,
  onViewRules,
  hasApprovedSettings,
}: {
  snapshot: AnalysisSnapshot;
  candidate: Candidate;
  sources: ProjectSource[];
  onViewRules: () => void;
  hasApprovedSettings: boolean;
}) {
  const summary = snapshot.rule_changes;
  if (!summary || summary.revision !== snapshot.candidate_revision) {
    return hasApprovedSettings ? (
      <div className="grid justify-items-start gap-2">
        <p className={muted}>
          The change summary is unavailable for this revision.
        </p>
        <Button variant="link" onClick={onViewRules}>
          Review draft collection rules
        </Button>
      </div>
    ) : null;
  }
  if (!summary.entries.length) return null;
  return (
    <section
      className="grid justify-items-start gap-2"
      aria-label="Collection rule changes"
    >
      <h3 className="m-0 text-body-sm font-semibold">
        Collection rule changes
      </h3>
      <ul className="m-0 grid gap-2 pl-5 text-body-sm">
        {summary.entries.map(({ project_source_id, field_id, kind }) => (
          <li
            className="break-all"
            key={JSON.stringify([project_source_id, field_id])}
          >
            {sourceName(project_source_id, sources, candidate)} ·{" "}
            {field_id === null
              ? "List navigation"
              : (candidate.fields.find((field) => field.field_id === field_id)
                  ?.display_name ?? "Field mapping")}
            <span className={muted}> · {actions[kind]}</span>
          </li>
        ))}
      </ul>
      <Button variant="link" onClick={onViewRules}>
        View collection rules
      </Button>
    </section>
  );
}
