"use client";

import { AccountSettingsFrame } from "./AccountSettingsFrame";
import {
  AccountSettingsFrameContext,
  type AccountSettingsFrameProps,
} from "../model/accountSettingsFrameContext";
import { AccountSettingsPending } from "./AccountSettingsPending";
import { useAccountSettings } from "../model/useAccountSettings";
import { RequireSession } from "./RequireSession";
import { useContext, type ReactNode } from "react";
import {
  AccountProfileProvider,
  AccountSessionProvider,
  AccountWithdrawalProvider,
} from "../model/accountSettingsContext";
import { AccountDeletionReceipt } from "./AccountDeletionReceipt";
import { AccountDeletionVerification } from "./AccountDeletionVerification";
function renderStandaloneFrame(props: AccountSettingsFrameProps) {
  return <AccountSettingsFrame {...props} />;
}

export function AccountSettings({
  heading,
  children,
}: {
  heading: ReactNode;
  children: ReactNode;
}) {
  const account = useAccountSettings();
  const renderFrame =
    useContext(AccountSettingsFrameContext) ?? renderStandaloneFrame;
  if (account.withdrawal === "accepted") {
    return <AccountDeletionReceipt />;
  }

  return (
    <RequireSession
      checkingFallback={renderFrame({
        disabled: true,
        children: <AccountSettingsPending heading={heading} />,
      })}
    >
      {renderFrame({
        onNavigate: account.onNavigate,
        userId:
          account.withdrawal === "idle"
            ? account.profile.data?.userId
            : undefined,
        disabled: account.withdrawal === "idle" && account.profile.loading,
        name: account.withdrawal === "idle" ? account.accountName : undefined,
        hideNavigation: account.withdrawal !== "idle",
        children: (
          <AccountWithdrawalProvider value={account.deletion}>
            {account.withdrawal === "uncertain" ? (
              <AccountDeletionVerification />
            ) : (
              <AccountProfileProvider value={account.profile}>
                <AccountSessionProvider value={account.session}>
                  <div className="grid gap-8">
                    {heading}
                    {children}
                  </div>
                </AccountSessionProvider>
              </AccountProfileProvider>
            )}
          </AccountWithdrawalProvider>
        ),
      })}
    </RequireSession>
  );
}
