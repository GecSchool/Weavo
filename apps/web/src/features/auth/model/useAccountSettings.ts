"use client";

import type { FormEvent } from "react";
import { useMutation } from "@tanstack/react-query";
import { useRouter } from "next/navigation";
import { useUnsavedChanges } from "@/shared/model/useUnsavedChanges";
import { useAuthRuntime } from "./AuthProvider";
import { useAccountProfileForm } from "./useAccountProfileForm";
import { useAccountWithdrawal } from "./useAccountWithdrawal";

export function useAccountSettings() {
  const { session } = useAuthRuntime();
  const router = useRouter();
  const deletion = useAccountWithdrawal();
  const { dirty, saveName, ...profile } = useAccountProfileForm(
    deletion.state === "idle",
  );
  const unsaved = useUnsavedChanges(dirty);
  const logout = useMutation({
    mutationFn: () => session.logout(),
    onSuccess: () => router.replace("/login"),
  });
  const busy =
    profile.savePending || logout.isPending || deletion.withdrawalPending;

  return {
    onNavigate: unsaved.onNavigate,
    accountName: profile.data?.name,
    withdrawal: deletion.state,
    profile: {
      ...profile,
      busy,
      canSave: profile.canSave && !busy,
      submitName(event: FormEvent<HTMLFormElement>) {
        event.preventDefault();
        if (!busy) saveName();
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
    deletion: {
      busy,
      confirmOpen: deletion.confirmOpen,
      withdrawalPending: deletion.withdrawalPending,
      withdrawalFailed: deletion.withdrawalFailed,
      openConfirm: deletion.openConfirm,
      deleteAccount() {
        if (!busy) deletion.requestWithdrawal();
      },
    },
  };
}
