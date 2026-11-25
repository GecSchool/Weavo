import { Table } from "@/shared/components/ui/Table";
import { Button } from "@/shared/components/ui/Button";
import type { ActiveSchema } from "@/features/projects/types/activeSchema";
import type { AnalysisField, AnalysisSnapshot } from "../types/analysis";
import { dashboardSectionTitle } from "@/shared/components/workspaceStyles";
import { heading, muted } from "./reviewStyles";
import { firstSample } from "../model/analysisReviewData";

export function CommonFieldsSection({
  snapshot,
  fields,
  initial,
  active,
  disabled,
  onEdit,
  onAdd,
}: {
  snapshot: AnalysisSnapshot;
  fields: AnalysisField[];
  initial: boolean;
  active?: ActiveSchema | null;
  disabled: boolean;
  onEdit: (field: AnalysisField) => void;
  onAdd: () => void;
}) {
  return (
    <section className="grid gap-4">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <h2 className={initial ? dashboardSectionTitle : heading}>
          Common fields
        </h2>
        <Button variant="outline" onClick={onAdd} disabled={disabled}>
          Add field
        </Button>
      </div>
      <p className={muted}>
        Check the suggested mappings, reasoning and samples before approving.
      </p>
      <Table
        variant="lined"
        className={initial ? "text-body-sm-relaxed" : undefined}
      >
        <thead className={initial ? "text-body-xs-relaxed" : "text-body-xs"}>
          <tr>
            <th className="font-normal">
              {initial ? "Display name / API name" : "Field"}
            </th>
            {!initial && (
              <>
                <th className="font-normal">Current API name</th>
                <th className="font-normal">Draft API name</th>
              </>
            )}
            <th className="font-normal">Type</th>
            <th className="font-normal">Source sample</th>
            <th className="font-normal">
              {initial ? "Mapping status" : "Recommendation"}
            </th>
            <th className="sr-only font-normal">Action</th>
          </tr>
        </thead>
        <tbody>
          {fields.map((field) => (
            <tr key={field.field_id}>
              <td>
                <span className="text-label-sm">{field.display_name}</span>
                {initial && (
                  <code className="block font-ui text-body-xs-relaxed text-muted-foreground">
                    {field.api_name}
                  </code>
                )}
              </td>
              {!initial && (
                <>
                  <td>
                    {active?.fields.find(
                      ({ field_id }) => field_id === field.field_id,
                    )?.api_name ?? "—"}
                  </td>
                  <td>{field.api_name}</td>
                </>
              )}
              <td>{field.type}</td>
              <td className="max-w-64 break-words">
                {firstSample(field, snapshot)}
              </td>
              <td>
                {initial
                  ? field.recommendation_reason
                    ? "Suggested"
                    : "—"
                  : field.recommendation_reason || "—"}
              </td>
              <td>
                <Button
                  variant="link"
                  size="sm"
                  disabled={disabled}
                  onClick={() => onEdit(field)}
                  aria-label={`Edit ${field.display_name}`}
                >
                  Edit
                </Button>
              </td>
            </tr>
          ))}
        </tbody>
      </Table>
      {initial && fields.some((field) => field.recommendation_reason) && (
        <section aria-label="Recommendation rationale" className="grid gap-2">
          <h3 className="m-0 text-stat-value">Review rationale and samples</h3>
          <ul className="m-0 grid gap-1 pl-5 text-body-sm-relaxed">
            {fields
              .filter((field) => field.recommendation_reason)
              .map((field) => (
                <li key={field.field_id}>
                  {field.display_name}: {field.recommendation_reason}
                </li>
              ))}
          </ul>
        </section>
      )}
      {!fields.length && (
        <p className={muted}>There are no common fields in this draft.</p>
      )}
    </section>
  );
}
