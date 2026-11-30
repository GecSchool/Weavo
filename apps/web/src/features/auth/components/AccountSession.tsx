"use client";

import { Button } from "@/shared/components/ui/Button";
import { useAccountSessionSettings } from "../model/accountSettingsContext";
import { AccountSessionSection } from "./AccountSessionSection";

export function AccountSession() {
  const account = useAccountSessionSettings();

  return (
    <AccountSessionSection>
      <Button
        variant="outline"
        onClick={account.signOut}
        disabled={account.busy}
      >
        {account.logoutPending ? "Signing out…" : "Sign out"}
      </Button>
      {account.logoutFailed && (
        <p className="m-0 text-body-sm text-destructive" role="alert">
          We couldn’t confirm that you signed out. Try again.
        </p>
      )}
    </AccountSessionSection>
  );
}
