import { useContext, useId, type ComponentProps } from "react";
import { FormField } from "@/shared/components/ui/FormField";
import { RuleIssueIds } from "./RuleIssueContext";

export function RuleField({
  label,
  compactLabel,
  path,
  children,
}: Pick<ComponentProps<typeof FormField>, "label" | "children"> & {
  compactLabel?: boolean;
  path: string;
}) {
  const id = useId();
  const issue = useContext(RuleIssueIds).get(path);
  return (
    <FormField
      id={id}
      label={label}
      labelClassName={compactLabel ? "text-rule-label" : undefined}
    >
      {(control) =>
        children({
          ...control,
          "aria-invalid": issue ? true : undefined,
          "aria-describedby": issue,
        })
      }
    </FormField>
  );
}
