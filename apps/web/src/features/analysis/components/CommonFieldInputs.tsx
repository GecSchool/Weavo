import { analysisFieldTypes, type AnalysisField } from "../types/analysis";

import { RuleInput } from "./RuleInput";
import { RuleSelect } from "./RuleSelect";

export function CommonFieldInputs({
  field,
  setField,
}: {
  field: AnalysisField;
  setField: (field: AnalysisField) => void;
}) {
  return (
    <>
      <RuleInput
        label="Display name"
        path="display_name"
        value={field.display_name}
        onChange={(display_name) => setField({ ...field, display_name })}
      />
      <RuleInput
        label="API name"
        path="api_name"
        value={field.api_name}
        onChange={(api_name) => setField({ ...field, api_name })}
      />
      <RuleSelect
        label="Type"
        path="type"
        value={field.type}
        options={analysisFieldTypes}
        onChange={(type) => setField({ ...field, type })}
      />
      <RuleInput
        label="Display order"
        path="display_order"
        type="number"
        value={
          Number.isFinite(field.display_order)
            ? String(field.display_order)
            : ""
        }
        onChange={(value) =>
          setField({
            ...field,
            display_order: value === "" ? NaN : Number(value),
          })
        }
      />
      <RuleInput
        label="Description"
        path="description"
        value={field.description ?? ""}
        onChange={(description) =>
          setField({ ...field, description: description || null })
        }
      />
      <p className="m-0 text-body-xs text-muted-foreground">
        This user-defined field allows null.
      </p>
    </>
  );
}
