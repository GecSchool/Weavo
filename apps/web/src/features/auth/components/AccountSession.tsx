"use client";

import { Button } from "@/shared/components/ui/Button";
import { useAccountSettingsContext } from "../model/accountSettingsContext";
import { sectionTitle } from "@/shared/components/workspaceStyles";
const muted = "m-0 text-body-sm leading-body-sm text-muted-foreground";

export function AccountSession() {
  const account = useAccountSettingsContext("session");

  return (
    <section
      aria-labelledby="session-heading"
      className="grid justify-items-start gap-2"
    >
      <h2 id="session-heading" className={sectionTitle}>
        Session
      </h2>
      <p className={muted}>Sign out of your current session.</p>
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
    </section>
  );
}
