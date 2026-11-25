import { useContext, useId } from "react";
import { FormField } from "@/shared/components/ui/FormField";
import { Input } from "@/shared/components/ui/Input";
import { RuleIssueIds } from "./RuleIssueContext";
type TextProps = {
  label: string;
  compactLabel?: boolean;
  path: string;
  value: string;
  onChange: (value: string) => void;
  type?: "text" | "number" | "url";
};

export function RuleInput({
  label,
  compactLabel,
  path,
  value,
  onChange,
  type = "text",
}: TextProps) {
  const id = useId();
  const issue = useContext(RuleIssueIds).get(path);
  return (
    <FormField
      id={id}
      label={label}
      labelClassName={compactLabel ? "text-rule-label" : undefined}
    >
      {(field) => (
        <Input
          {...field}
          aria-invalid={issue ? true : undefined}
          aria-describedby={issue}
          type={type}
          value={value}
          onChange={(event) => onChange(event.target.value)}
        />
      )}
    </FormField>
  );
}
