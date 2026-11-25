"use client";

import { LoadingPlaceholder } from "@/shared/components/LoadingPlaceholder";
import { Skeleton } from "@/shared/components/ui/Skeleton";
import { Button } from "@/shared/components/ui/Button";
import { FormField } from "@/shared/components/ui/FormField";
import { Input } from "@/shared/components/ui/Input";
import { useAccountSettingsContext } from "../model/accountSettingsContext";
import { sectionTitle } from "@/shared/components/workspaceStyles";
const muted = "m-0 text-body-sm leading-body-sm text-muted-foreground";

export function AccountProfile() {
  const account = useAccountSettingsContext("profile");

  return (
    <>
      {account.loading && (
        <LoadingPlaceholder label="Loading profile…">
          <div className="grid w-full max-w-profile-name gap-4">
            <Skeleton className="h-4 w-1/4" />
            <Skeleton className="h-4 w-2/3" />
            <Skeleton className="h-9 w-full" />
          </div>
        </LoadingPlaceholder>
      )}
      {account.failed && (
        <div className="grid justify-items-start gap-2">
          <p role="alert" className={muted}>
            We couldn’t load your profile.
          </p>
          <Button variant="outline" onClick={account.retry}>
            Try again
          </Button>
        </div>
      )}
      {account.data && (
        <section aria-labelledby="profile-heading" className="grid gap-4">
          <h2 id="profile-heading" className={sectionTitle}>
            Profile
          </h2>
          <dl className="m-0 grid gap-1">
            <dt className="text-body-xs text-muted-foreground">Email</dt>
            <dd className="m-0 text-body-sm">{account.data.email}</dd>
          </dl>
          <form
            onSubmit={account.submitName}
            noValidate
            className="mt-4 grid w-full max-w-profile-name justify-items-start gap-3"
          >
            <div className="w-full">
              <FormField
                id="account-name"
                label="Name"
                error={
                  !account.valid && "Enter a name between 1 and 50 characters."
                }
              >
                {(field) => (
                  <Input
                    {...field}
                    required
                    value={account.name}
                    disabled={account.busy}
                    onChange={(event) => account.changeName(event.target.value)}
                  />
                )}
              </FormField>
            </div>
            <Button type="submit" variant="outline" disabled={!account.canSave}>
              {account.savePending ? "Saving…" : "Save name"}
            </Button>
            {account.saved && (
              <p className={muted} role="status">
                Name saved.
              </p>
            )}
            {account.saveFailed && (
              <p className="m-0 text-body-sm text-destructive" role="alert">
                We couldn’t save your name. Try again.
              </p>
            )}
          </form>
        </section>
      )}
    </>
  );
}
