"use client";

import { isVerificationCode } from "./verificationCode";
import { useMutation } from "@tanstack/react-query";
import { useRef, useState, type FormEvent } from "react";
import { ApiError } from "@/shared/types/ApiError";
import type { VerificationPurpose } from "../types/account";
import { useAuthRuntime } from "./AuthProvider";

type Step = "email" | "code" | "password" | "complete";
type Field = "email" | "code" | "password" | "confirmation";

export const passwordRule =
  "Use at least 10 characters, including a letter, a number, and a special character.";

const emptyValues = { email: "", code: "", password: "", confirmation: "" };

function codeConfirmationWasRejected(error: unknown) {
  return (
    error instanceof ApiError &&
    error.kind === "http" &&
    error.status !== undefined &&
    error.status >= 400 &&
    error.status < 500 &&
    error.status !== 408
  );
}

export function useVerification(purpose: VerificationPurpose) {
  const { account, session } = useAuthRuntime();
  const [values, setValues] = useState(emptyValues);
  const [proof, setProof] = useState("");
  const [step, setStep] = useState<Step>("email");
  const [error, setError] = useState<{ field?: Field; text: string }>();
  const [notice, setNotice] = useState("");
  const [mustResend, setMustResend] = useState(false);
  const busy = useRef(false);
  const send = useMutation({
    mutationFn: (email: string) => account.sendCode(purpose, email),
    gcTime: 0,
  });
  const verify = useMutation({
    mutationFn: (input: { email: string; code: string }) =>
      account.confirmCode(purpose, input),
    gcTime: 0,
  });
  const finish = useMutation({
    mutationFn: (input: { email: string; proof: string; password: string }) =>
      account.submitPassword(purpose, input),
    gcTime: 0,
  });

  async function sendCode(email: string) {
    try {
      await send.mutateAsync(email);
      setValues({ ...emptyValues, email });
      setProof("");
      setMustResend(false);
      setStep("code");
      setNotice(
        purpose === "reset"
          ? "Request received. If an account exists for this email, check your inbox."
          : "Verification code requested. Check your inbox.",
      );
    } catch {
      setError({
        text:
          step === "code"
            ? "We couldn’t confirm the resend. Request a fresh code before continuing."
            : "We couldn’t request a verification code. Try again.",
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
    setProof("");
    setValues({ ...emptyValues, email: values.email });
    setMustResend(true);
    setStep("code");
  }

  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    await attempt(async () => {
      if (step === "email") {
        const email = values.email.trim();
        if (!/^[^\s@]+@[^\s@]+$/.test(email)) {
          setError({ field: "email", text: "Enter a valid email address." });
          return;
        }
        await sendCode(email);
      }

      if (step === "code") {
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
          setProof(
            await verify.mutateAsync({
              email: values.email,
              code: values.code,
            }),
          );
          setValues((previous) => ({ ...previous, code: "" }));
          setStep("password");
        } catch (failure) {
          if (codeConfirmationWasRejected(failure)) {
            setError({
              field: "code",
              text: "The code couldn’t be verified. Check it or request a new code.",
            });
          } else {
            requireNewCode();
            setError({
              text: "Verification could not be confirmed. Request a new code before trying again.",
            });
          }
        } finally {
          verify.reset();
        }
      }

      if (step === "password") {
        const { email, password, confirmation } = values;
        const strong =
          password.length >= 10 &&
          /[A-Za-z]/.test(password) &&
          /[0-9]/.test(password) &&
          /[!-/:-@\[-`{-~]/.test(password);
        if (!strong) {
          setError({ field: "password", text: passwordRule });
          return;
        }
        if (password !== confirmation) {
          setError({ field: "confirmation", text: "Passwords don’t match." });
          return;
        }
        try {
          await finish.mutateAsync({ email, password, proof });
          setProof("");
          setValues(emptyValues);
          setStep("complete");
          if (purpose === "reset") session.forget();
        } catch (failure) {
          if (
            failure instanceof ApiError &&
            failure.status === 422 &&
            failure.code === "INVALID_PASSWORD"
          ) {
            setError({
              field: "password",
              text: "Choose another password that meets the requirements.",
            });
          } else {
            requireNewCode();
            setError({
              text:
                purpose === "signup"
                  ? "We couldn’t confirm account creation. Sign in if your account is ready, or request a new code."
                  : "We couldn’t confirm the password update. Request a new code before trying again.",
            });
          }
        } finally {
          finish.reset();
        }
      }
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
        setValues({ ...emptyValues, email: values.email });
        setMustResend(false);
        setStep("email");
      }
    },
    resend: () =>
      attempt(async () => {
        requireNewCode();
        await sendCode(values.email);
      }),
    submit,
  };
}
