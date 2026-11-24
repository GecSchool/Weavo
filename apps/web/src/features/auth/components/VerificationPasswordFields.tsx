import { FormField } from "@/shared/components/ui/FormField";
import { Input } from "@/shared/components/ui/Input";
import { passwordRule, useVerification } from "../model/useVerification";
export function VerificationPasswordFields({
  form,
  reset,
}: {
  form: ReturnType<typeof useVerification>;
  reset: boolean;
}) {
  const { pending, setField, values, error } = form;
  return (
    <>
      <FormField
        id="verification-password"
        label={reset ? "New password" : "Password"}
        hint={passwordRule}
        error={
          error?.field === "password" && <span role="alert">{error.text}</span>
        }
      >
        {(field) => (
          <Input
            {...field}
            type="password"
            required
            disabled={pending}
            autoComplete="new-password"
            placeholder={reset ? "Enter a new password" : "Create a password"}
            value={values.password}
            onChange={(event) => setField("password", event.target.value)}
          />
        )}
      </FormField>
      <FormField
        id="verification-confirmation"
        label={reset ? "Confirm new password" : "Confirm password"}
        error={
          error?.field === "confirmation" && (
            <span role="alert">{error.text}</span>
          )
        }
      >
        {(field) => (
          <Input
            {...field}
            type="password"
            required
            disabled={pending}
            autoComplete="new-password"
            placeholder={
              reset ? "Re-enter your new password" : "Re-enter your password"
            }
            value={values.confirmation}
            onChange={(event) => setField("confirmation", event.target.value)}
          />
        )}
      </FormField>
    </>
  );
}
