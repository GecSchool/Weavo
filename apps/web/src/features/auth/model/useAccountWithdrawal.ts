import { useState } from "react";
import { useMutation } from "@tanstack/react-query";
import {
  isCanceledRequest,
  isRejectedRequest,
} from "@/shared/model/apiFailure";
import { useAuthRuntime } from "./AuthProvider";

export function useAccountWithdrawal() {
  const { account, session } = useAuthRuntime();
  const [confirmOpen, setConfirmOpen] = useState(false);
  const [state, setState] = useState<"idle" | "uncertain" | "accepted">("idle");
  const withdraw = useMutation({
    mutationFn: () => account.withdraw(),
    onSuccess: () => {
      setState("accepted");
      setConfirmOpen(false);
      session.forget();
    },
    onError: (error) => {
      if (!isCanceledRequest(error) && !isRejectedRequest(error)) {
        setState("uncertain");
        setConfirmOpen(false);
      }
    },
  });

  return {
    state,
    confirmOpen,
    withdrawalPending: withdraw.isPending,
    withdrawalFailed: withdraw.isError,
    openConfirm(open: boolean) {
      if (withdraw.isPending) return;
      withdraw.reset();
      setConfirmOpen(open);
    },
    requestWithdrawal: () => withdraw.mutate(),
  };
}
