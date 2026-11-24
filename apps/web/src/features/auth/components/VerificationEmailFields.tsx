import { FormField } from "@/shared/components/ui/FormField";
import { Input } from "@/shared/components/ui/Input";
import { useVerification } from "../model/useVerification";
export function VerificationEmailFields({
  form,
}: {
  form: ReturnType<typeof useVerification>;
}) {
  const { pending, setField, values, error } = form;
  return (
    <FormField
      id="verification-email"
      label="Email address"
      error={error?.field === "email" && <span role="alert">{error.text}</span>}
    >
      {(field) => (
        <Input
          {...field}
          type="email"
          required
          disabled={pending}
          autoComplete="email"
          placeholder="you@example.com"
          value={values.email}
          onChange={(event) => setField("email", event.target.value)}
        />
      )}
    </FormField>
  );
}
