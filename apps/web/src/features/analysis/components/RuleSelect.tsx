import { Select } from "@/shared/components/ui/Select";
import { RuleField } from "./RuleField";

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
  return (
    <RuleField label={label} compactLabel={compactLabel} path={path}>
      {(field) => (
        <Select
          {...field}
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
    </RuleField>
  );
}
