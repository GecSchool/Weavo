"use client";

import Link from "next/link";
import { Icon } from "@/shared/components/ui/Icon";
import { WorkspaceShell } from "@/shared/components/WorkspaceShell";
import { useAccountSettings } from "../model/useAccountSettings";
import { RequireSession } from "./RequireSession";
import type { ReactNode } from "react";
import {
  AccountProfileProvider,
  AccountSessionProvider,
  AccountWithdrawalProvider,
} from "../model/accountSettingsContext";
import { AccountDeletionReceipt } from "./AccountDeletionReceipt";
import { AccountDeletionVerification } from "./AccountDeletionVerification";
export function AccountSettings({ children }: { children: ReactNode }) {
  const account = useAccountSettings();
  if (account.withdrawal === "accepted") {
    return <AccountDeletionReceipt />;
  }

  return (
    <RequireSession>
      <WorkspaceShell
        title="Account"
        onNavigate={account.onNavigate}
        headerAction={
          account.withdrawal === "idle" ? account.accountName : undefined
        }
        navigation={
          account.withdrawal === "idle" && (
            <Link
              href="/projects"
              onNavigate={account.onNavigate}
              className="flex w-fit items-center gap-2 text-body-xs-relaxed text-muted-foreground no-underline hover:underline"
            >
              <Icon name="back" size="sm" /> All projects
            </Link>
          )
        }
        footer={
          account.withdrawal === "idle" && (
            <Link
              href="/account/settings"
              aria-current="page"
              className="block rounded-md bg-background p-3 text-label-sm text-foreground no-underline"
            >
              Account settings
            </Link>
          )
        }
      >
        <AccountWithdrawalProvider value={account.deletion}>
          {account.withdrawal === "uncertain" ? (
            <AccountDeletionVerification />
          ) : (
            <AccountProfileProvider value={account.profile}>
              <AccountSessionProvider value={account.session}>
                <div className="grid gap-8">{children}</div>
              </AccountSessionProvider>
            </AccountProfileProvider>
          )}
        </AccountWithdrawalProvider>
      </WorkspaceShell>
    </RequireSession>
  );
}
