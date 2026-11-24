import { useState } from "react";
import { Button } from "@/shared/components/ui/Button";
import { Dialog } from "@/shared/components/ui/Dialog";
import { Select } from "@/shared/components/ui/Select";
import type { RecordField, RecordsSort } from "../types/records";

const label = "grid gap-1 text-body-sm font-medium";
const fieldOptions = (fields: RecordField[]) =>
  fields.map((field) => ({ value: field.api_name, label: field.display_name }));

export function SortDialog({
  fields,
  sort,
  onSave,
  close,
}: {
  fields: RecordField[];
  sort: RecordsSort;
  onSave: (value: RecordsSort) => void;
  close: () => void;
}) {
  const [draft, setDraft] = useState(sort);
  return (
    <Dialog
      open
      onOpenChange={(open) => {
        if (!open) close();
      }}
      title="Sort records"
      actions={
        <>
          <Button variant="outline" onClick={close}>
            Cancel
          </Button>
          <Button onClick={() => onSave(draft)}>Apply sort</Button>
        </>
      }
    >
      <div className="mt-4 grid gap-4">
        <label className={label} htmlFor="record-sort-field">
          Field
          <Select
            id="record-sort-field"
            options={fieldOptions(fields)}
            value={draft.field}
            onValueChange={(field) => setDraft({ ...draft, field })}
          />
        </label>
        <label className={label} htmlFor="record-sort-direction">
          Direction
          <Select
            id="record-sort-direction"
            options={[
              { value: "asc", label: "Ascending" },
              { value: "desc", label: "Descending" },
            ]}
            value={draft.direction}
            onValueChange={(direction) =>
              setDraft({
                ...draft,
                direction: direction === "asc" ? "asc" : "desc",
              })
            }
          />
        </label>
      </div>
    </Dialog>
  );
}
