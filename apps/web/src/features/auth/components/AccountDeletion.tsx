"use client";

import { Button } from "@/shared/components/ui/Button";
import { AlertDialog } from "@/shared/components/ui/Dialog";
import { useAccountWithdrawalSettings } from "../model/accountSettingsContext";
import { AccountDangerSection } from "./AccountDangerSection";

export function AccountDeletion() {
  const account = useAccountWithdrawalSettings();

  return (
    <>
      <AccountDangerSection>
        <Button
          variant="destructive"
          onClick={() => account.openConfirm(true)}
          disabled={account.busy}
        >
          Delete account
        </Button>
      </AccountDangerSection>
      <AlertDialog
        open={account.confirmOpen}
        onOpenChange={account.openConfirm}
        appearance="flat"
        title="Delete your account?"
        description="Your account, owned projects, collected data, API keys and source connections will be removed. Shared sources used by other projects remain available."
        actions={
          <>
            <Button
              variant="outline"
              onClick={() => account.openConfirm(false)}
              disabled={account.withdrawalPending}
            >
              Cancel
            </Button>
            <Button
              variant="destructive"
              onClick={account.deleteAccount}
              disabled={account.withdrawalPending}
            >
              {account.withdrawalPending ? "Sending…" : "Delete account"}
            </Button>
          </>
        }
      >
        <p className="mt-3 mb-0 text-body-xs text-muted-foreground">
          Cleanup begins after your request is accepted and may continue in the
          background.
        </p>
        {account.withdrawalFailed && (
          <p role="alert" className="mt-3 mb-0 text-body-sm text-destructive">
            We couldn’t send your deletion request. Try again.
          </p>
        )}
      </AlertDialog>
    </>
  );
}
