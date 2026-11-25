import { useId, useState } from "react";
import { Button } from "@/shared/components/ui/Button";
import { Icon } from "@/shared/components/ui/Icon";
import { operatorLabels, recordControlsFields } from "../model/recordFilters";
import type { RecordField, RecordsFilter, RecordsSort } from "../types/records";
import { FilterDialog } from "./FilterDialog";
import { SortDialog } from "./SortDialog";
import { FieldsDialog } from "./FieldsDialog";
export function RecordControls({
  fields,
  filters,
  sort,
  selected,
  onFilters,
  onSort,
  onFields,
}: {
  fields: RecordField[];
  filters: RecordsFilter[];
  sort: RecordsSort;
  selected: string[];
  onFilters: (value: RecordsFilter[]) => void;
  onSort: (value: RecordsSort) => void;
  onFields: (value: string[]) => void;
}) {
  const [panel, setPanel] = useState<"filter" | "sort" | "fields">();
  const filterValueId = useId();
  const options = recordControlsFields(fields);
  const name = (id: string) =>
    options.find(({ api_name }) => api_name === id)?.display_name ?? id;
  const close = () => setPanel(undefined);
  return (
    <div className="grid grid-cols-1 gap-3" aria-label="Data controls">
      <div className="flex flex-wrap gap-2">
        {filters.map((filter, index) => {
          const fieldName = name(filter.field);
          const checksNull = filter.operator === "is_null";
          const condition =
            checksNull && filter.value === "false"
              ? "Is not null"
              : operatorLabels[filter.operator];
          const value = filter.value === "" ? '""' : filter.value;
          const descriptionId = `${filterValueId}-${index}`;
          return (
            <Button
              key={`${filter.field}:${filter.operator}`}
              variant="outline"
              className="h-auto min-h-(--size-control-default) min-w-0 max-w-full py-2 text-left whitespace-normal"
              onClick={() =>
                onFilters(filters.filter((_, position) => position !== index))
              }
              aria-label={`Remove filter for ${fieldName}, ${condition}`}
              aria-describedby={checksNull ? undefined : descriptionId}
            >
              <span className="min-w-0 break-words">
                {fieldName} · {condition}
                {!checksNull && (
                  <>
                    {" · "}
                    <span id={descriptionId}>{value}</span>
                  </>
                )}
              </span>
              <Icon name="close" size="sm" className="shrink-0" />
            </Button>
          );
        })}
        <Button variant="outline" onClick={() => setPanel("filter")}>
          Add filter
        </Button>
        <Button
          variant="outline"
          className="min-w-0 max-w-full"
          title={`Sort: ${name(sort.field)}`}
          onClick={() => setPanel("sort")}
        >
          <span className="truncate">Sort: {name(sort.field)}</span>{" "}
          <span className="shrink-0">
            {sort.direction === "asc" ? "↑" : "↓"}
          </span>
        </Button>
        {fields.length > 0 && (
          <Button variant="ghost" onClick={() => setPanel("fields")}>
            Fields
          </Button>
        )}
      </div>
      <p className="m-0 text-body-xs text-muted-foreground">
        Filters are combined with AND.
      </p>
      {panel === "filter" && (
        <FilterDialog
          fields={options}
          filters={filters}
          onAdd={(filter) => {
            onFilters([...filters, filter]);
            close();
          }}
          close={close}
        />
      )}
      {panel === "sort" && (
        <SortDialog
          fields={options}
          sort={sort}
          onSave={(value) => {
            onSort(value);
            close();
          }}
          close={close}
        />
      )}
      {panel === "fields" && (
        <FieldsDialog
          fields={fields}
          selected={selected}
          onSave={(value) => {
            onFields(value);
            close();
          }}
          close={close}
        />
      )}
    </div>
  );
}
