import { FormField } from "@/shared/components/ui/FormField";
import { Input } from "@/shared/components/ui/Input";
import { passwordRule } from "../model/verificationValidation";

export function VerificationPasswordFields({
  password,
  confirmation,
  onPasswordChange,
  onConfirmationChange,
  passwordError,
  confirmationError,
  readOnly,
  reset,
}: {
  password: string;
  confirmation: string;
  onPasswordChange: (value: string) => void;
  onConfirmationChange: (value: string) => void;
  passwordError?: string;
  confirmationError?: string;
  readOnly: boolean;
  reset: boolean;
}) {
  return (
    <>
      <FormField
        id="verification-password"
        label={reset ? "New password" : "Password"}
        hint={passwordRule}
        feedback={{
          message: passwordError
            ? { kind: "field-error", text: passwordError }
            : undefined,
        }}
      >
        {(field) => (
          <Input
            {...field}
            type="password"
            required
            readOnly={readOnly}
            autoComplete="new-password"
            placeholder={reset ? "Enter a new password" : "Create a password"}
            value={password}
            onChange={(event) => onPasswordChange(event.target.value)}
          />
        )}
      </FormField>
      <FormField
        id="verification-confirmation"
        label={reset ? "Confirm new password" : "Confirm password"}
        feedback={{
          message: confirmationError
            ? { kind: "field-error", text: confirmationError }
            : undefined,
        }}
      >
        {(field) => (
          <Input
            {...field}
            type="password"
            required
            readOnly={readOnly}
            autoComplete="new-password"
            placeholder={
              reset ? "Re-enter your new password" : "Re-enter your password"
            }
            value={confirmation}
            onChange={(event) => onConfirmationChange(event.target.value)}
          />
        )}
      </FormField>
    </>
  );
}
