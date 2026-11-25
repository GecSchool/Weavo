"use client";

import { Button } from "@/shared/components/ui/Button";
import { AlertDialog } from "@/shared/components/ui/Dialog";
import { useAccountSettingsContext } from "../model/accountSettingsContext";
import { sectionTitle } from "@/shared/components/workspaceStyles";
const muted = "m-0 text-body-sm leading-body-sm text-muted-foreground";

export function AccountDeletion() {
  const account = useAccountSettingsContext("deletion");

  return (
    <>
      <section
        aria-labelledby="danger-heading"
        className="grid justify-items-start gap-2"
      >
        <h2 id="danger-heading" className={sectionTitle}>
          Danger zone
        </h2>
        <p className={muted}>Delete your account and all projects you own.</p>
        <p className="m-0 text-body-xs text-muted-foreground">
          You will review the impact before sending your request.
        </p>
        <Button
          variant="destructive"
          onClick={() => account.openConfirm(true)}
          disabled={account.busy}
        >
          Delete account
        </Button>
      </section>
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
