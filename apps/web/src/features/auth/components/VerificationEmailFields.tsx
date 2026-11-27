import { FormField } from "@/shared/components/ui/FormField";
import { Input } from "@/shared/components/ui/Input";
import { useVerification } from "../model/useVerification";
import { VerificationFeedback } from "./VerificationFeedback";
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
      reserveErrorSpace={!error || error.field === "email"}
      error={
        error?.field === "email" && (
          <VerificationFeedback text={error.text} error />
        )
      }
      hint={
        error &&
        !error.field && (
          <div className="-mt-2 py-0.5">
            <VerificationFeedback text={error.text} error />
          </div>
        )
      }
    >
      {(field) => (
        <Input
          {...field}
          type="email"
          required
          readOnly={pending}
          autoComplete="email"
          placeholder="you@example.com"
          value={values.email}
          onChange={(event) => setField("email", event.target.value)}
        />
      )}
    </FormField>
  );
}
