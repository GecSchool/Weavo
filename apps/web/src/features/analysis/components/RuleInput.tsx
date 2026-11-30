import { Input } from "@/shared/components/ui/Input";
import { RuleField } from "./RuleField";
type TextProps = {
  label: string;
  compactLabel?: boolean;
  path: string;
  value: string;
  onChange: (value: string) => void;
  onBlur?: (value: string) => void;
  type?: "text" | "number" | "url";
};

export function RuleInput({
  label,
  compactLabel,
  path,
  value,
  onChange,
  onBlur,
  type = "text",
}: TextProps) {
  return (
    <RuleField label={label} compactLabel={compactLabel} path={path}>
      {(field) => (
        <Input
          {...field}
          type={type}
          value={value}
          onChange={(event) => onChange(event.currentTarget.value)}
          onBlur={onBlur && ((event) => onBlur(event.currentTarget.value))}
        />
      )}
    </RuleField>
  );
}
