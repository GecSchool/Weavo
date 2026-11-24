"use client";

import { useUnsavedChanges } from "@/shared/model/useUnsavedChanges";
import { useMutation } from "@tanstack/react-query";
import { useRouter } from "next/navigation";
import { useState, type FormEvent } from "react";
import { useAuthRuntime } from "./AuthProvider";
import { useUpdateAccountName } from "./useUpdateAccountName";
import {
  isCanceledRequest,
  isRejectedRequest,
} from "@/shared/model/apiFailure";
import { useCurrentAccount } from "./useCurrentAccount";

export function useAccountSettings() {
  const { account, session } = useAuthRuntime();
  const router = useRouter();
  const [draft, setDraft] = useState<string>();
  const [saved, setSaved] = useState(false);
  const [confirming, setConfirming] = useState(false);
  const [withdrawal, setWithdrawal] = useState<
    "idle" | "uncertain" | "accepted"
  >("idle");
  const profile = useCurrentAccount(withdrawal === "idle");
  const save = useUpdateAccountName();
  const logout = useMutation({
    mutationFn: () => session.logout(),
    onSuccess: () => router.replace("/login"),
  });
  const withdraw = useMutation({
    mutationFn: () => account.withdraw(),
    onSuccess: () => {
      setWithdrawal("accepted");
      setConfirming(false);
      session.forget();
    },
    onError: (error) => {
      if (!isCanceledRequest(error) && !isRejectedRequest(error)) {
        setWithdrawal("uncertain");
        setConfirming(false);
      }
    },
  });
  const name = draft ?? profile.data?.name ?? "";
  const normalized = name.trim();
  const valid = normalized.length >= 1 && normalized.length <= 50;
  const busy = save.isPending || logout.isPending || withdraw.isPending;

  const unsaved = useUnsavedChanges(
    withdrawal === "idle" &&
      !!profile.data &&
      (normalized !== profile.data.name || save.isPending),
  );

  return {
    onNavigate: unsaved.onNavigate,
    accountName: profile.data?.name,
    profile: {
      loading: profile.isPending,
      failed: profile.isError,
      retry: () => void profile.refetch(),
      data: profile.data,
      name,
      valid,
      saved,
      busy,
      savePending: save.isPending,
      saveFailed: save.isError,
      canSave: valid && normalized !== profile.data?.name && !busy,
      changeName(value: string) {
        setDraft(value);
        setSaved(false);
        save.reset();
      },
      submitName(event: FormEvent<HTMLFormElement>) {
        event.preventDefault();
        if (valid && normalized !== profile.data?.name && !busy) {
          save.mutate(normalized, {
            onSuccess: () => {
              setDraft(undefined);
              setSaved(true);
            },
          });
        }
      },
    },
    session: {
      busy,
      logoutPending: logout.isPending,
      logoutFailed: logout.isError,
      signOut() {
        if (!busy && unsaved.confirmNavigation()) logout.mutate();
      },
    },
    withdrawal,
    deletion: {
      busy,
      confirmOpen: confirming,
      withdrawalPending: withdraw.isPending,
      withdrawalFailed: withdraw.isError,
      openConfirm(open: boolean) {
        if (withdraw.isPending) return;
        withdraw.reset();
        setConfirming(open);
      },
      deleteAccount() {
        if (!busy) withdraw.mutate();
      },
    },
  };
}
