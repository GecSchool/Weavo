import type { CSSProperties, ReactNode } from "react";
import { Table } from "@/shared/components/ui/Table";
import { Button } from "@/shared/components/ui/Button";
import { Icon } from "@/shared/components/ui/Icon";
import type { ProjectSource } from "@/features/projects/types/projectApi";
import { connectorForField } from "../model/fieldConnectorRules";
import type { AnalysisField, Candidate } from "../types/analysis";
import type { EditorSelection } from "../types/analysisEditor";
import { muted } from "./reviewStyles";
import { sourceName, includedRules } from "../model/analysisReviewData";
import { DraftAddButton } from "./DraftAddButton";

const locationLabel = {
  LIST: "List page",
  DETAIL: "Detail page",
  ABSENT: "Not present",
};
const sourceCell = "sticky left-0 z-10 bg-background";
const headerButton =
  "w-fit min-w-0 max-w-full justify-start text-start text-rule-column";

function sourceLabelParts(label: string) {
  const value = label.replace(/^https?:\/\//i, "");
  const [path] = value.split(/[?#]/, 1);
  const lastSlash = path.replace(/\/$/, "").lastIndexOf("/");
  if (lastSlash < 0) return { prefix: value, suffix: "" };
  return { prefix: value.slice(0, lastSlash), suffix: value.slice(lastSlash) };
}

export function CollectionRulesSection({
  candidate,
  fields,
  sources,
  disabled,
  onEdit,
  onAdd,
  sourceAddition,
}: {
  candidate: Candidate;
  fields: AnalysisField[];
  sources: ProjectSource[];
  disabled: boolean;
  onEdit: (selected: EditorSelection) => void;
  onAdd: () => void;
  sourceAddition?: ReactNode;
}) {
  const included = includedRules(candidate);

  return (
    <section className="grid min-w-0 gap-4">
      <div className="grid min-w-0 gap-1">
        <h2 className="m-0 text-rule-title">Collection rules</h2>
        <p className={muted}>
          Select a source to edit list navigation or a cell to edit extraction.
        </p>
      </div>
      <Table
        variant="plain"
        containerProps={{
          className: "min-w-0 -m-1 p-1",
          tabIndex: 0,
          role: "region",
          "aria-label": "Sources and fields",
        }}
        style={{ "--rule-field-count": fields.length } as CSSProperties}
        className="min-w-[calc(var(--rule-source-width)+var(--rule-field-count)*var(--rule-field-width)+var(--rule-action-width))] table-fixed [--rule-source-width:--spacing(32)] [--rule-field-width:--spacing(47.5)] [--rule-action-width:--spacing(28)] sm:[--rule-source-width:--spacing(55)] border-separate border-spacing-0 [&_tr>*]:border-0 [&_tr>*]:border-b [&_tr>*]:border-solid [&_tr>*]:border-border"
      >
        <colgroup>
          <col
            className={fields.length ? "w-(--rule-source-width)" : undefined}
          />
          {fields.map(({ field_id }) => (
            <col key={field_id} />
          ))}
          <col className="w-(--rule-action-width)" />
        </colgroup>
        <thead>
          <tr className="h-11">
            <th
              scope="col"
              className={`${sourceCell} px-3 text-rule-caption uppercase text-muted-foreground`}
            >
              Source
            </th>
            {fields.map((field) => (
              <th scope="col" key={field.field_id} className="text-left">
                <Button
                  variant="ghost"
                  size="sm"
                  disabled={disabled}
                  onClick={() =>
                    onEdit({ type: "field", field, existing: true })
                  }
                  className={`${headerButton} h-auto min-h-size-control-sm whitespace-normal`}
                >
                  <span className="min-w-0 line-clamp-2 wrap-anywhere">
                    {field.display_name}
                  </span>
                  <Icon
                    name="chevron-right"
                    className="size-3 shrink-0 text-muted-foreground"
                  />
                </Button>
              </th>
            ))}
            <th scope="col" className="text-left">
              <DraftAddButton
                aria-label="Add field"
                disabled={disabled}
                onClick={onAdd}
              >
                Add field
              </DraftAddButton>
            </th>
          </tr>
        </thead>
        <tbody>
          {included.map((rule) => {
            const label = sourceName(
              rule.project_source_id,
              sources,
              candidate,
            );
            const { prefix, suffix } = sourceLabelParts(label);
            return (
              <tr key={rule.project_source_id} className="h-16">
                <th
                  scope="row"
                  className={`${sourceCell} text-left font-normal`}
                >
                  <Button
                    variant="ghost"
                    size="sm"
                    aria-label={`Edit list navigation for ${label}`}
                    onClick={() => onEdit({ type: "navigation", rule })}
                    disabled={disabled}
                    className={`${headerButton} gap-1`}
                  >
                    <span className="flex min-w-0">
                      <span className="min-w-0 truncate">{prefix}</span>
                      {suffix && (
                        <span className="max-w-3/4 shrink-0 truncate">
                          {suffix}
                        </span>
                      )}
                    </span>
                    <Icon name="chevron-right" className="size-3 shrink-0" />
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
                        aria-label={`Edit ${field.display_name} rule for ${label}`}
                        className="h-auto min-h-size-control-sm w-full min-w-0 flex-col items-start gap-1 px-3 py-1 text-left"
                        onClick={() =>
                          onEdit({
                            type: "connector",
                            sourceId: rule.project_source_id,
                            fieldName: field.display_name,
                            connector,
                          })
                        }
                      >
                        <span className="font-normal">
                          {locationLabel[connector.location]}
                        </span>
                        {connector.selector && (
                          <span className="w-full truncate text-rule-caption font-normal text-muted-foreground">
                            {connector.selector}
                          </span>
                        )}
                      </Button>
                    </td>
                  );
                })}
                <td />
              </tr>
            );
          })}
        </tbody>
      </Table>
      {!included.length && (
        <p className={muted}>
          There are no included sources with collection rules.
        </p>
      )}
      {sourceAddition}
    </section>
  );
}
