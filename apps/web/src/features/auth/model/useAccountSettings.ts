"use client";

import { useUnsavedChanges } from "@/shared/model/useUnsavedChanges";
import { useMutation, useQueryClient } from "@tanstack/react-query";
import { useRouter } from "next/navigation";
import { useState, type FormEvent } from "react";
import { ApiError } from "@/shared/types/ApiError";
import { useAuthRuntime } from "./AuthProvider";
import { accountKey } from "./accountQueries";
import { useCurrentAccount } from "./useCurrentAccount";

export function useAccountSettings() {
  const { account, session } = useAuthRuntime();
  const queryClient = useQueryClient();
  const router = useRouter();
  const [draft, setDraft] = useState<string>();
  const [saved, setSaved] = useState(false);
  const [confirming, setConfirming] = useState(false);
  const [withdrawal, setWithdrawal] = useState<
    "idle" | "uncertain" | "accepted"
  >("idle");
  const profile = useCurrentAccount(withdrawal === "idle");
  const save = useMutation({
    mutationFn: (name: string) => account.updateName(name),
    onSuccess: (updated) => {
      queryClient.setQueryData(accountKey, updated);
      setDraft(undefined);
      setSaved(true);
    },
  });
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
      if (
        !(error instanceof ApiError) ||
        error.kind !== "http" ||
        error.status === undefined ||
        error.status === 408 ||
        error.status >= 500
      ) {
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
    withdrawal === "idle" && !!profile.data && normalized !== profile.data.name,
  );

  return {
    onNavigate: unsaved.onNavigate,
    retryProfile: () => void profile.refetch(),
    profile,
    name,
    valid,
    saved,
    busy,
    confirmOpen: confirming,
    withdrawal,
    savePending: save.isPending,
    logoutPending: logout.isPending,
    withdrawalPending: withdraw.isPending,
    saveFailed: save.isError,
    logoutFailed: logout.isError,
    withdrawalFailed: withdraw.isError,
    canSave: valid && normalized !== profile.data?.name && !busy,
    changeName(value: string) {
      setDraft(value);
      setSaved(false);
      save.reset();
    },
    submitName(event: FormEvent<HTMLFormElement>) {
      event.preventDefault();
      if (valid && normalized !== profile.data?.name && !busy) {
        save.mutate(normalized);
      }
    },
    signOut() {
      if (!busy && unsaved.confirmNavigation()) logout.mutate();
    },
    openConfirm(open: boolean) {
      if (withdraw.isPending) return;
      withdraw.reset();
      setConfirming(open);
    },
    deleteAccount() {
      if (!busy) withdraw.mutate();
    },
  };
}
