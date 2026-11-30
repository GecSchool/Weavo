import { Table } from "@/shared/components/ui/Table";
import { Badge } from "@/shared/components/ui/Badge";
import { Button } from "@/shared/components/ui/Button";
import type { ActiveSchema } from "@/features/projects/types/activeSchema";
import type { AnalysisField, AnalysisSnapshot } from "../types/analysis";
import { dashboardSectionTitle } from "@/shared/components/workspaceStyles";
import { heading, muted } from "./reviewStyles";
import { firstSample } from "../model/analysisReviewData";
import { DraftAddButton } from "./DraftAddButton";

export function CommonFieldsSection({
  snapshot,
  fields,
  initial,
  sampleNotice,
  selectedFieldId,
  active,
  disabled,
  onEdit,
  onAdd,
}: {
  snapshot: AnalysisSnapshot;
  fields: AnalysisField[];
  initial: boolean;
  sampleNotice?: string;
  selectedFieldId?: string;
  active?: ActiveSchema | null;
  disabled: boolean;
  onEdit: (field: AnalysisField) => void;
  onAdd: () => void;
}) {
  const suggestedFields = fields.filter((field) => field.recommendation_reason);

  return (
    <section className={initial ? "grid min-w-0 gap-4" : "grid gap-4"}>
      <h2 className={initial ? dashboardSectionTitle : heading}>
        Common fields
      </h2>
      <p className={muted}>
        Check the suggested mappings, reasoning and samples before approving.
      </p>
      <Table
        variant="lined"
        className={
          initial ? "min-w-2xl table-fixed text-body-sm-relaxed" : undefined
        }
      >
        {initial && (
          <colgroup>
            <col className="w-[20.6%]" />
            <col className="w-[13.6%]" />
            <col className="w-[36.6%]" />
            <col className="w-26.5" />
            <col />
          </colgroup>
        )}
        <thead
          className={
            initial
              ? "text-body-xs-relaxed text-muted-foreground"
              : "text-body-xs"
          }
        >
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
            {initial ? (
              <th scope="col" className="relative">
                <span className="sr-only">Action</span>
              </th>
            ) : (
              <th className="sr-only font-normal">Action</th>
            )}
          </tr>
        </thead>
        <tbody>
          {fields.map((field) => (
            <tr
              key={field.field_id}
              className={
                selectedFieldId === field.field_id ? "bg-secondary" : undefined
              }
            >
              <td className={initial ? "wrap-anywhere" : undefined}>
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
                      ({ fieldId }) => fieldId === field.field_id,
                    )?.apiName ?? "—"}
                  </td>
                  <td>{field.api_name}</td>
                </>
              )}
              <td>{field.type}</td>
              <td
                className={initial ? "wrap-anywhere" : "max-w-64 break-words"}
              >
                {firstSample(field, snapshot)}
              </td>
              <td>
                {initial && field.recommendation_reason ? (
                  <Badge variant="secondary" className="w-22.5 justify-center">
                    Suggested
                  </Badge>
                ) : (
                  field.recommendation_reason || "—"
                )}
              </td>
              <td>
                <Button
                  variant={initial ? "ghost" : "link"}
                  size="sm"
                  disabled={disabled}
                  onClick={() => onEdit(field)}
                  aria-label={`Edit ${field.display_name}`}
                  aria-current={
                    selectedFieldId === field.field_id ? true : undefined
                  }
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
      <DraftAddButton
        aria-label="Add field"
        disabled={disabled}
        onClick={onAdd}
        className="justify-self-start"
      >
        Add field
      </DraftAddButton>
      {initial && (suggestedFields.length > 0 || sampleNotice) && (
        <section aria-label="Recommendation rationale" className="grid gap-2">
          <h3 className="m-0 text-stat-value">Review rationale and samples</h3>
          {suggestedFields.length > 0 && (
            <ul className="m-0 grid gap-1 pl-5 text-body-sm-relaxed">
              {suggestedFields.map((field) => (
                <li key={field.field_id}>
                  {field.display_name}: {field.recommendation_reason}
                </li>
              ))}
            </ul>
          )}
          {sampleNotice && (
            <p
              role="status"
              className="m-0 text-body-xs-relaxed text-muted-foreground"
            >
              {sampleNotice}
            </p>
          )}
        </section>
      )}
    </section>
  );
}
