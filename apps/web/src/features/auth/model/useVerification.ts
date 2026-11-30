"use client";

import {
  INITIAL_VERIFICATION_PROGRESS,
  type VerificationProgress,
} from "./verificationProgress";
import { useVerificationRequests } from "./useVerificationRequests";
import { readEmailAddress } from "./authValidation";
import { isVerificationCode } from "./verificationCode";
import {
  canRetryVerificationStep,
  validateVerificationPassword,
} from "./verificationValidation";
import { useRef, useState, type FormEvent } from "react";
import type { VerificationPurpose } from "../types/account";
import { useAuthRuntime } from "./AuthProvider";

type Field = "email" | "code" | "password" | "confirmation";

const EMPTY_VERIFICATION_VALUES = {
  email: "",
  code: "",
  password: "",
  confirmation: "",
};

export function useVerification(purpose: VerificationPurpose) {
  const { session } = useAuthRuntime();
  const [values, setValues] = useState(EMPTY_VERIFICATION_VALUES);
  const [progress, setProgress] = useState<VerificationProgress>(
    INITIAL_VERIFICATION_PROGRESS,
  );
  const { step, proof, mustResend } = progress;
  const [error, setError] = useState<{ field?: Field; text: string }>();
  const [notice, setNotice] = useState("");
  const busy = useRef(false);
  const { send, verify, finish } = useVerificationRequests(purpose);

  async function sendCode(email: string) {
    try {
      await send.mutateAsync(email);
      setValues({ ...EMPTY_VERIFICATION_VALUES, email });
      setProgress({ step: "code", proof: "", mustResend: false });
      setNotice(
        purpose === "reset"
          ? "Request received. If an account exists for this email, check your inbox."
          : "Verification code requested. Check your inbox.",
      );
    } catch {
      if (step === "code") requireNewCode();
      setError({
        text:
          step === "code"
            ? "We couldn’t confirm the resend. Request a fresh code."
            : "Couldn’t send the code. Try again.",
      });
    } finally {
      send.reset();
    }
  }

  async function attempt(operation: () => Promise<void>) {
    if (busy.current) return;
    busy.current = true;
    setError(undefined);
    setNotice("");
    try {
      await operation();
    } finally {
      busy.current = false;
    }
  }

  function requireNewCode() {
    setValues({ ...EMPTY_VERIFICATION_VALUES, email: values.email });
    setProgress({ step: "code", proof: "", mustResend: true });
  }

  async function submitEmail() {
    const email = readEmailAddress(values.email);
    if (!email) {
      setError({ field: "email", text: "Enter a valid email address." });
      return;
    }
    await sendCode(email);
  }

  async function submitCode() {
    if (mustResend || !isVerificationCode(values.code)) {
      setError({
        field: "code",
        text: mustResend
          ? "Request a new code to continue."
          : "Enter the 6-digit code.",
      });
      return;
    }
    try {
      const verifiedProof = await verify.mutateAsync({
        email: values.email,
        code: values.code,
      });
      setValues((previous) => ({ ...previous, code: "" }));
      setProgress({
        step: "password",
        proof: verifiedProof,
        mustResend: false,
      });
    } catch (failure) {
      if (canRetryVerificationStep("code", failure)) {
        setError({
          field: "code",
          text: "The code couldn’t be verified. Check it or request a new code.",
        });
      } else {
        requireNewCode();
        setError({
          text: "Verification could not be confirmed. Request a new code.",
        });
      }
    } finally {
      verify.reset();
    }
  }

  async function submitPassword() {
    const { email, password, confirmation } = values;
    const validationError = validateVerificationPassword(
      password,
      confirmation,
    );
    if (validationError) {
      setError(validationError);
      return;
    }
    try {
      await finish.mutateAsync({ email, password, proof });
      setValues(EMPTY_VERIFICATION_VALUES);
      setProgress({ step: "complete", proof: "", mustResend: false });
      if (purpose === "reset") session.forget();
    } catch (failure) {
      if (canRetryVerificationStep("password", failure)) {
        setError({
          field: "password",
          text: "Choose another password.",
        });
      } else {
        requireNewCode();
        setError({
          text:
            purpose === "signup"
              ? "We couldn’t confirm account creation. Sign in or request a new code."
              : "We couldn’t confirm the password update. Request a new code.",
        });
      }
    } finally {
      finish.reset();
    }
  }

  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    await attempt(async () => {
      if (step === "email") await submitEmail();
      else if (step === "code") await submitCode();
      else if (step === "password") await submitPassword();
    });
  }

  return {
    step,
    values,
    error,
    notice,
    mustResend,
    pending: send.isPending || verify.isPending || finish.isPending,
    setField(field: Field, value: string) {
      setValues((previous) => ({ ...previous, [field]: value }));
      if (error?.field === field) setError(undefined);
    },
    back() {
      if (busy.current) return;
      setError(undefined);
      setNotice("");
      if (step === "password") {
        requireNewCode();
      } else {
        setValues({ ...EMPTY_VERIFICATION_VALUES, email: values.email });
        setProgress(INITIAL_VERIFICATION_PROGRESS);
      }
    },
    resend: () => attempt(() => sendCode(values.email)),
    submit,
  };
}
