import type { AnalysisSnapshot } from "../types/analysis";

export function InitialApprovalSummary({
  includedCount,
  fieldCount,
  validationStatus,
  removalOnly,
}: {
  includedCount: number;
  fieldCount: number;
  validationStatus: AnalysisSnapshot["validation_status"];
  removalOnly: boolean;
}) {
  return (
    <dl className="m-0 grid text-body-sm">
      {[
        [
          "Sources included",
          `${includedCount} ${includedCount === 1 ? "source" : "sources"}`,
        ],
        [
          "Common fields",
          `${fieldCount} ${fieldCount === 1 ? "field" : "fields"}`,
        ],
        [
          "Validation",
          validationStatus === "PASSED"
            ? "Passed"
            : (validationStatus ?? "Unavailable"),
        ],
        [
          "After approval",
          removalOnly ? "Source removal begins" : "Initial collection begins",
        ],
      ].map(([label, value]) => (
        <div
          key={label}
          className="flex flex-wrap justify-between gap-2 border-0 border-t border-solid border-border py-4"
        >
          <dt className="text-muted-foreground">{label}</dt>
          <dd className="m-0 font-medium">{value}</dd>
        </div>
      ))}
    </dl>
  );
}
