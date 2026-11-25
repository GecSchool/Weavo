import { useContext, useId } from "react";
import { FormField } from "@/shared/components/ui/FormField";
import { Select } from "@/shared/components/ui/Select";
import { RuleIssueIds } from "./RuleIssueContext";

export function RuleSelect<T extends string>({
  label,
  compactLabel,
  path,
  value,
  options,
  onChange,
}: {
  label: string;
  compactLabel?: boolean;
  path: string;
  value: T;
  options: readonly T[];
  onChange: (value: T) => void;
}) {
  const id = useId();
  const issue = useContext(RuleIssueIds).get(path);
  return (
    <FormField
      id={id}
      label={label}
      labelClassName={compactLabel ? "text-rule-label" : undefined}
    >
      {(field) => (
        <Select
          {...field}
          aria-invalid={issue ? true : undefined}
          aria-describedby={issue}
          value={value}
          options={options.map((item) => ({
            value: item,
            label: item.replaceAll("_", " "),
          }))}
          onValueChange={(nextValue) => {
            const match = options.find((item) => item === nextValue);
            if (match !== undefined) onChange(match);
          }}
        />
      )}
    </FormField>
  );
}
