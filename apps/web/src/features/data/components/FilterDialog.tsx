import { useRecordFilter } from "../model/useRecordFilter";
import { Button } from "@/shared/components/ui/Button";
import { FormField } from "@/shared/components/ui/FormField";
import { Dialog } from "@/shared/components/ui/Dialog";
import { Input } from "@/shared/components/ui/Input";
import { Select } from "@/shared/components/ui/Select";
import { operatorLabels, recordFieldOptions } from "../model/recordFilters";
import type { RecordField, RecordsFilter } from "../types/records";

const label = "grid gap-1 text-body-sm font-medium";
export function FilterDialog({
  fields,
  filters,
  onAdd,
  close,
}: {
  fields: RecordField[];
  filters: RecordsFilter[];
  onAdd: (value: RecordsFilter) => void;
  close: () => void;
}) {
  const {
    field,
    operator,
    value,
    error,
    operators,
    bySource,
    submit,
    changeField,
    changeOperator,
    changeValue,
    completeUrlInput,
  } = useRecordFilter(fields, filters, onAdd);
  const inputType =
    field.type === "datetime"
      ? "datetime-local"
      : field.type === "string"
        ? "text"
        : field.type;
  const choices = operator === "is_null" || field.type === "boolean";
  const localDateTime = !choices && field.type === "datetime";
  const valueHint = bySource
    ? "Use the source_id from the Data API."
    : localDateTime
      ? `Time zone: ${Intl.DateTimeFormat().resolvedOptions().timeZone}. The filter is sent in UTC.`
      : undefined;
  return (
    <Dialog
      open
      onOpenChange={(open) => {
        if (!open) close();
      }}
      title="Add filter"
      actions={
        <>
          <Button variant="outline" onClick={close}>
            Cancel
          </Button>
          <Button type="submit" form="records-filter-form">
            Apply filter
          </Button>
        </>
      }
    >
      <form
        id="records-filter-form"
        noValidate
        className="mt-4 grid gap-4"
        onSubmit={(event) => {
          event.preventDefault();
          submit();
        }}
      >
        <label className={label} htmlFor="record-filter-field">
          Field
          <Select
            id="record-filter-field"
            options={recordFieldOptions(fields)}
            value={field.apiName}
            onValueChange={changeField}
          />
        </label>
        <label className={label} htmlFor="record-filter-operator">
          Operator
          <Select
            id="record-filter-operator"
            options={operators.map((value) => ({
              value,
              label: operatorLabels[value],
            }))}
            value={operator}
            onValueChange={changeOperator}
          />
        </label>
        <FormField
          id="record-filter-value"
          label="Value"
          labelClassName="text-body-sm font-medium"
          hint={valueHint}
          feedback={{
            lines: 2,
            message: error ? { kind: "field-error", text: error } : undefined,
          }}
        >
          {(control) =>
            choices ? (
              <Select
                {...control}
                options={[
                  {
                    value: "true",
                    label: operator === "is_null" ? "Is null" : "True",
                  },
                  {
                    value: "false",
                    label: operator === "is_null" ? "Is not null" : "False",
                  },
                ]}
                value={value}
                onValueChange={changeValue}
              />
            ) : (
              <Input
                {...control}
                type={inputType}
                step={localDateTime ? 1 : undefined}
                value={value}
                onChange={(event) => changeValue(event.currentTarget.value)}
                onBlur={completeUrlInput}
              />
            )
          }
        </FormField>
      </form>
    </Dialog>
  );
}
