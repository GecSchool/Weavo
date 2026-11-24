"use client";

import { Button } from "@/shared/components/ui/Button";
import { useAccountSettingsContext } from "../model/accountSettingsContext";
const muted = "m-0 text-body-sm leading-body-sm text-muted-foreground";

export function AccountDeletionVerification() {
  const account = useAccountSettingsContext("deletion");

  return (
    <div className="grid justify-items-start gap-4">
      <h1 className="m-0 text-auth-heading leading-auth-heading font-semibold">
        Checking deletion request
      </h1>
      <p className={muted} role="alert">
        We couldn’t confirm whether your request was received. Your account is
        temporarily unavailable.
      </p>
      <Button
        onClick={account.deleteAccount}
        disabled={account.withdrawalPending}
      >
        {account.withdrawalPending ? "Checking…" : "Check again"}
      </Button>
    </div>
  );
}
