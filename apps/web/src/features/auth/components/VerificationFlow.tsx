"use client";

import { VerificationPasswordFields } from "./VerificationPasswordFields";
import { VerificationCodeFields } from "./VerificationCodeFields";
import { VerificationEmailFields } from "./VerificationEmailFields";
import Link from "next/link";
import type { ReactNode } from "react";
import { Button, buttonClasses } from "@/shared/components/ui/Button";
import { classes } from "@/shared/components/ui/classNames";
import { Icon } from "@/shared/components/ui/Icon";
import type { FormFeedback } from "@/shared/components/ui/FormFieldFeedback";
import { useVerification } from "../model/useVerification";
import type { VerificationPurpose } from "../types/account";
import { AuthShell } from "./AuthShell";

const content = {
  signup: {
    email: {
      title: "Create your account",
      description: "Start by verifying your email address.",
      label: "01 / 03 · EMAIL",
      action: "Send verification code",
    },
    code: {
      title: "Check your inbox",
      description: "Enter the 6-digit code sent to your email.",
      label: "02 / 03 · VERIFY EMAIL",
      action: "Verify email",
    },
    password: {
      title: "Set your password",
      description: "Choose and confirm a password to create your account.",
      label: "03 / 03 · SET PASSWORD",
      action: "Create account",
    },
    complete: {
      title: "Account created",
      description: "Your account is ready. Sign in to continue.",
    },
  },
  reset: {
    email: {
      title: "Reset your password",
      description: "If an account exists, we will send a verification code.",
      label: "01 / 03 · EMAIL",
      action: "Send verification code",
    },
    code: {
      title: "Enter your code",
      description: "Enter your code to continue.",
      label: "02 / 03 · CODE",
      action: "Continue",
    },
    password: {
      title: "Choose a new password",
      description: "Enter and confirm your new password.",
      label: "03 / 03 · NEW PASSWORD",
      action: "Reset password",
    },
    complete: {
      title: "Password updated",
      description: "Your password has been changed. Sign in to continue.",
    },
  },
} as const;

export function VerificationFlow({
  purpose,
  children,
}: {
  purpose: VerificationPurpose;
  children: ReactNode;
}) {
  const form = useVerification(purpose);
  const { step, error, pending, mustResend, values, setField } = form;
  const copy = content[purpose][step];
  if (step === "complete") {
    return (
      <AuthShell
        title={copy.title}
        description={copy.description}
        motionKey={step}
        centered
      >
        <Link
          href="/login"
          className={buttonClasses({ className: "w-full no-underline" })}
        >
          Back to sign in
        </Link>
      </AuthShell>
    );
  }

  const { label, action } = content[purpose][step];
  const reset = purpose === "reset";
  const codeBlocked = step === "code" && mustResend;
  const invalidResetCode = reset && step === "code" && error?.field === "code";
  const requestMessage: FormFeedback["message"] =
    error && !error.field
      ? { kind: "form-error", text: error.text }
      : undefined;

  return (
    <AuthShell
      motionKey={step === "email" ? undefined : step}
      title={invalidResetCode ? "Check your code" : copy.title}
      description={
        codeBlocked ? "Request a new code to continue." : copy.description
      }
      beforeHeading={
        <>
          {step !== "email" && (
            <Button
              variant="ghost"
              size="sm"
              className="absolute -top-auth-back left-0 disabled:[opacity:1]"
              disabled={pending}
              onClick={form.back}
            >
              <Icon name="back" size="sm" />
              Back
            </Button>
          )}
          <p className="m-0 text-label-xs text-muted-foreground">{label}</p>
        </>
      }
      footer={children}
    >
      <form
        className="grid"
        noValidate
        aria-busy={pending}
        onSubmit={form.submit}
      >
        {step === "email" && (
          <VerificationEmailFields
            value={values.email}
            onChange={(value) => setField("email", value)}
            readOnly={pending}
            message={
              error?.field === "email"
                ? { kind: "field-error", text: error.text }
                : requestMessage
            }
          />
        )}
        {step === "code" && (
          <VerificationCodeFields
            value={values.code}
            onChange={(value) => setField("code", value)}
            disabled={mustResend}
            readOnly={pending}
            message={
              error?.field === "code"
                ? { kind: "field-error", text: error.text }
                : (requestMessage ??
                  (form.notice
                    ? { kind: "status", text: form.notice }
                    : undefined))
            }
            onResend={() => void form.resend()}
          />
        )}
        {step === "password" && (
          <VerificationPasswordFields
            reset={reset}
            readOnly={pending}
            password={values.password}
            confirmation={values.confirmation}
            onPasswordChange={(value) => setField("password", value)}
            onConfirmationChange={(value) => setField("confirmation", value)}
            passwordError={error?.field === "password" ? error.text : undefined}
            confirmationError={
              error?.field === "confirmation" ? error.text : undefined
            }
          />
        )}
        <Button
          type="submit"
          className={classes(
            "mt-auth-submit",
            pending && !codeBlocked && "disabled:[opacity:1]",
          )}
          disabled={pending || codeBlocked}
        >
          {pending ? "Please wait…" : action}
        </Button>
      </form>
    </AuthShell>
  );
}
