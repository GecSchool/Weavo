import { muted } from "@/shared/components/workspaceStyles";
import { AccountSettings } from "@/features/auth/components/AccountSettings";
import { AccountProfile } from "@/features/auth/components/AccountProfile";
import { AccountSession } from "@/features/auth/components/AccountSession";
import { AccountDeletion } from "@/features/auth/components/AccountDeletion";
import { Separator } from "@/shared/components/ui/Separator";

export default function AccountSettingsPage() {
  return (
    <AccountSettings>
      <div className="grid gap-2">
        <p className="m-0 text-body-xs text-muted-foreground">
          ACCOUNT SETTINGS
        </p>
        <h1 className="m-0 text-auth-heading leading-auth-heading font-semibold">
          Account settings
        </h1>
        <p className={muted}>Manage your profile and account access.</p>
      </div>
      <AccountProfile />
      <Separator />
      <AccountSession />
      <Separator />
      <AccountDeletion />
    </AccountSettings>
  );
}
