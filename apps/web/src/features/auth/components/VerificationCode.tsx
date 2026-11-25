import {
  normalizeVerificationCode,
  verificationCodeLength,
} from "../model/verificationCode";
import { useState } from "react";
import { FormField } from "@/shared/components/ui/FormField";

type VerificationCodeProps = {
  value: string;
  onChange: (value: string) => void;
  disabled: boolean;
  error?: string;
};

export function VerificationCode({
  value,
  onChange,
  disabled,
  error,
}: VerificationCodeProps) {
  const [cursor, setCursor] = useState(value.length);
  return (
    <FormField
      id="verification-code"
      label="Verification code"
      error={error && <span role="alert">{error}</span>}
    >
      {(field) => (
        <div className="group relative w-full max-w-auth-code">
          <div aria-hidden="true" className="grid grid-cols-6 gap-2">
            {Array.from({ length: verificationCodeLength }, (_, index) => (
              <span
                key={index}
                className={`grid h-auth-code-cell place-items-center rounded-md border border-solid text-body-sm ${error ? "border-destructive" : "border-input"} ${index === Math.min(cursor, verificationCodeLength - 1) ? (error ? "group-focus-within:ring-1 group-focus-within:ring-destructive" : "group-focus-within:border-foreground group-focus-within:ring-1 group-focus-within:ring-foreground") : ""}`}
              >
                {value[index]}
              </span>
            ))}
          </div>
          <input
            {...field}
            type="text"
            inputMode="numeric"
            autoComplete="one-time-code"
            autoFocus={!disabled}
            required
            value={value}
            disabled={disabled}
            className="absolute inset-0 size-full p-0 opacity-0"
            onSelect={(event) =>
              setCursor(event.currentTarget.selectionStart ?? value.length)
            }
            onChange={(event) => {
              const code = normalizeVerificationCode(event.currentTarget.value);
              setCursor(
                Math.min(
                  event.currentTarget.selectionStart ?? code.length,
                  code.length,
                ),
              );
              onChange(code);
            }}
          />
        </div>
      )}
    </FormField>
  );
}
