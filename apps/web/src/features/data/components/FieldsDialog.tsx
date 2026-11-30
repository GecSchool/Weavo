import { selectedRecordFields } from "../model/recordFilters";
import { useState } from "react";
import { Button } from "@/shared/components/ui/Button";
import { Checkbox } from "@/shared/components/ui/Checkbox";
import { Dialog } from "@/shared/components/ui/Dialog";
import type { RecordField } from "../types/records";

export function FieldsDialog({
  fields,
  selected,
  onSave,
  close,
}: {
  fields: RecordField[];
  selected: string[];
  onSave: (value: string[]) => void;
  close: () => void;
}) {
  const [draft, setDraft] = useState(
    selected.length ? selected : fields.map(({ apiName }) => apiName),
  );
  return (
    <Dialog
      open
      onOpenChange={(open) => {
        if (!open) close();
      }}
      title="Displayed fields"
      description="Choose which fields to show in the table."
      actions={
        <>
          <Button variant="outline" onClick={close}>
            Cancel
          </Button>
          <Button
            disabled={!draft.length}
            onClick={() => onSave(selectedRecordFields(draft, fields))}
          >
            Apply fields
          </Button>
        </>
      }
    >
      <div className="mt-4 grid min-w-0 gap-3">
        {fields.map(({ apiName, displayName }) => (
          <label
            key={apiName}
            className="grid min-w-0 grid-cols-[auto_minmax(0,1fr)] items-start gap-2 text-body-sm"
          >
            <Checkbox
              checked={draft.includes(apiName)}
              onChange={(event) =>
                setDraft(
                  event.target.checked
                    ? [...draft, apiName]
                    : draft.filter((name) => name !== apiName),
                )
              }
            />
            <span className="wrap-anywhere">{displayName}</span>
          </label>
        ))}
      </div>
    </Dialog>
  );
}
