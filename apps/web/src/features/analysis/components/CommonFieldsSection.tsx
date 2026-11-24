import { Table } from "@/shared/components/ui/Table";
import { Button } from "@/shared/components/ui/Button";
import type { AnalysisField, AnalysisSnapshot } from "../types/analysis";
import { heading, muted } from "./reviewStyles";
import { firstSample } from "../model/analysisReviewData";

export function CommonFieldsSection({
  snapshot,
  fields,
  disabled,
  onEdit,
  onAdd,
}: {
  snapshot: AnalysisSnapshot;
  fields: AnalysisField[];
  disabled: boolean;
  onEdit: (field: AnalysisField) => void;
  onAdd: () => void;
}) {
  return (
    <section className="grid gap-4">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <h2 className={heading}>Common fields</h2>
        <Button variant="outline" onClick={onAdd} disabled={disabled}>
          Add field
        </Button>
      </div>
      <p className={muted}>
        Check the suggested mappings, reasoning and samples before approving.
      </p>
      <Table variant="lined">
        <thead>
          <tr>
            <th>Display name / API name</th>
            <th>Type</th>
            <th>Source sample</th>
            <th>Recommendation</th>
            <th className="sr-only">Action</th>
          </tr>
        </thead>
        <tbody>
          {fields.map((field) => (
            <tr key={field.field_id}>
              <td>
                {field.display_name}
                <code className="block text-body-xs text-muted-foreground">
                  {field.api_name}
                </code>
              </td>
              <td>{field.type}</td>
              <td className="max-w-64 break-words">
                {firstSample(field, snapshot)}
              </td>
              <td>{field.recommendation_reason || "—"}</td>
              <td>
                <Button
                  variant="link"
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
      {!fields.length && (
        <p className={muted}>There are no common fields in this draft.</p>
      )}
    </section>
  );
}
