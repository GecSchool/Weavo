import { FormField } from "@/shared/components/ui/FormField";
import { Input } from "@/shared/components/ui/Input";
import { passwordRule, useVerification } from "../model/useVerification";
import { VerificationFeedback } from "./VerificationFeedback";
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
        reserveErrorSpace
        error={
          error?.field === "password" && (
            <VerificationFeedback text={error.text} error />
          )
        }
      >
        {(field) => (
          <Input
            {...field}
            type="password"
            required
            readOnly={pending}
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
        reserveErrorSpace
        error={
          error?.field === "confirmation" && (
            <VerificationFeedback text={error.text} error />
          )
        }
      >
        {(field) => (
          <Input
            {...field}
            type="password"
            required
            readOnly={pending}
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
