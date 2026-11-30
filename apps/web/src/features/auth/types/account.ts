export type VerificationPurpose = "signup" | "reset";

export type Account = {
  userId: string;
  email: string;
  name: string;
};

export type VerificationInput = { email: string; code: string };

export type VerifiedPasswordInput = {
  email: string;
  proof: string;
  password: string;
};

export type AccountService = {
  sendCode: (purpose: VerificationPurpose, email: string) => Promise<void>;
  confirmCode: (
    purpose: VerificationPurpose,
    input: VerificationInput,
  ) => Promise<string>;
  submitPassword: (
    purpose: VerificationPurpose,
    input: VerifiedPasswordInput,
  ) => Promise<void>;
  getAccount: (signal?: AbortSignal) => Promise<Account>;
  updateName: (name: string) => Promise<Account>;
  withdraw: () => Promise<{ jobId: string }>;
};
