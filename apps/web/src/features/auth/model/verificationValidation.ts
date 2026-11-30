import { isRejectedRequest } from "@/shared/model/apiFailure";
import { ApiError } from "@/shared/types/ApiError";

export const passwordRule =
  "Use at least 10 characters, including a letter, a number, and a special character.";

export function validateVerificationPassword(
  password: string,
  confirmation: string,
) {
  const strong =
    password.length >= 10 &&
    /[A-Za-z]/.test(password) &&
    /[0-9]/.test(password) &&
    /[!-/:-@\[-`{-~]/.test(password);

  if (!strong) {
    return {
      field: "password",
      text: "Check the password requirements.",
    } as const;
  }
  if (password !== confirmation) {
    return { field: "confirmation", text: "Passwords don’t match." } as const;
  }
}

export function canRetryVerificationStep(
  step: "code" | "password",
  failure: unknown,
) {
  if (step === "code") return isRejectedRequest(failure);
  return (
    failure instanceof ApiError &&
    failure.status === 422 &&
    failure.code === "INVALID_PASSWORD"
  );
}
