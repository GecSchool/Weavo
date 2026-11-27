export const verificationCodeLength = 6;

export function normalizeVerificationCode(value: string) {
  return value.replace(/\D/g, "").slice(0, verificationCodeLength);
}

export function normalizeVerificationDraft(value: string) {
  return value.replace(/[^\d ]/g, "").slice(0, verificationCodeLength);
}

export function isVerificationCode(value: string) {
  return (
    value.length === verificationCodeLength &&
    value === normalizeVerificationCode(value)
  );
}
