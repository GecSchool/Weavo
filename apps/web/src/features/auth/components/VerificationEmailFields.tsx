import { FormField } from "@/shared/components/ui/FormField";
import { Input } from "@/shared/components/ui/Input";
import type { FormFeedback } from "@/shared/components/ui/FormFieldFeedback";

export function VerificationEmailFields({
  value,
  onChange,
  readOnly,
  message,
}: {
  value: string;
  onChange: (value: string) => void;
  readOnly: boolean;
  message?: FormFeedback["message"];
}) {
  return (
    <FormField
      id="verification-email"
      label="Email address"
      feedback={{ message }}
    >
      {(field) => (
        <Input
          {...field}
          type="email"
          required
          readOnly={readOnly}
          autoComplete="email"
          placeholder="you@example.com"
          value={value}
          onChange={(event) => onChange(event.target.value)}
        />
      )}
    </FormField>
  );
}
