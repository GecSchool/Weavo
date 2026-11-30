export type VerificationProgress =
  | { step: "email" | "complete"; proof: ""; mustResend: false }
  | { step: "code"; proof: ""; mustResend: boolean }
  | { step: "password"; proof: string; mustResend: false };

export const INITIAL_VERIFICATION_PROGRESS: VerificationProgress = {
  step: "email",
  proof: "",
  mustResend: false,
};
