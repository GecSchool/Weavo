import { useMutation } from "@tanstack/react-query";
import type { VerificationPurpose } from "../types/account";
import { useAuthRuntime } from "./AuthProvider";

export function useVerificationRequests(purpose: VerificationPurpose) {
  const { account } = useAuthRuntime();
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
  return { send, verify, finish };
}
