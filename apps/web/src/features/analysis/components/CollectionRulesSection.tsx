import { Table } from "@/shared/components/ui/Table";
import { Button } from "@/shared/components/ui/Button";
import type { ProjectSource } from "@/features/projects/types/projectApi";
import { connectorForField } from "../model/analysisRules";
import type { AnalysisField, Candidate } from "../types/analysis";
import type { EditorSelection } from "../types/analysisEditor";
import { muted } from "./reviewStyles";
import { SourceName } from "./SourceName";
import { sourceName, includedRules } from "../model/analysisReviewData";

const locationLabel = {
  LIST: "List page",
  DETAIL: "Detail page",
  ABSENT: "Not present",
};

export function CollectionRulesSection({
  candidate,
  fields,
  sources,
  disabled,
  onEdit,
  onAdd,
}: {
  candidate: Candidate;
  fields: AnalysisField[];
  sources: ProjectSource[];
  disabled: boolean;
  onEdit: (selected: EditorSelection) => void;
  onAdd: () => void;
}) {
  const included = includedRules(candidate);
  return (
    <section className="grid gap-4">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <h2 className="m-0 text-rule-title">Collection rules</h2>
      </div>
      <p className={muted}>
        Select a source to change list navigation or select a field cell to edit
        where its value is collected.
      </p>
      <Table variant="lined">
        <thead>
          <tr>
            <th scope="col" className="text-rule-caption uppercase">
              Source
            </th>
            {fields.map((field) => (
              <th scope="col" key={field.field_id} className="text-rule-column">
                <Button
                  variant="ghost"
                  size="sm"
                  disabled={disabled}
                  onClick={() =>
                    onEdit({ type: "field", field, existing: true })
                  }
                  className="text-rule-column"
                >
                  {field.display_name}
                </Button>
              </th>
            ))}
            <th scope="col">
              <Button
                variant="ghost"
                size="sm"
                onClick={onAdd}
                disabled={disabled}
              >
                Add field
              </Button>
            </th>
          </tr>
        </thead>
        <tbody>
          {included.map((rule) => (
            <tr key={rule.project_source_id}>
              <th scope="row" className="font-normal">
                <SourceName
                  label={sourceName(rule.project_source_id, sources, candidate)}
                />
                <Button
                  variant="link"
                  size="sm"
                  onClick={() => onEdit({ type: "navigation", rule })}
                  disabled={disabled}
                  className="h-auto min-h-(--size-control-sm) w-fit whitespace-normal px-0 text-start"
                >
                  Edit list navigation
                </Button>
              </th>
              {fields.map((field) => {
                const connector = connectorForField(rule, field.field_id);
                return (
                  <td key={field.field_id}>
                    <Button
                      variant="ghost"
                      size="sm"
                      disabled={disabled}
                      aria-label={`Edit ${field.display_name} rule for ${sourceName(rule.project_source_id, sources, candidate)}`}
                      className="h-auto max-w-72 flex-col items-start whitespace-normal py-1 px-2 text-left"
                      onClick={() =>
                        onEdit({
                          type: "connector",
                          sourceId: rule.project_source_id,
                          fieldName: field.display_name,
                          connector,
                        })
                      }
                    >
                      <span className="break-all font-normal">
                        {connector.selector ||
                          locationLabel[connector.location]}
                      </span>
                      <span className="text-rule-caption font-normal text-muted-foreground">
                        {connector.selector
                          ? locationLabel[connector.location]
                          : "No value"}
                      </span>
                    </Button>
                  </td>
                );
              })}
              <td />
            </tr>
          ))}
        </tbody>
      </Table>
      {!included.length && (
        <p className={muted}>
          There are no included sources with collection rules.
        </p>
      )}
    </section>
  );
}
