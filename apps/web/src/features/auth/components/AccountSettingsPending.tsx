import { AccountDangerSection } from "./AccountDangerSection";
import { AccountSessionSection } from "./AccountSessionSection";
import type { ReactNode } from "react";
import { Button } from "@/shared/components/ui/Button";
import { Separator } from "@/shared/components/ui/Separator";
import { AccountProfilePending } from "./AccountProfilePending";

export function AccountSettingsPending({ heading }: { heading: ReactNode }) {
  return (
    <div className="grid gap-8">
      {heading}
      <p role="status" className="sr-only">
        Checking your session…
      </p>
      <AccountProfilePending />
      <Separator />
      <AccountSessionSection>
        <Button variant="outline" disabled>
          Sign out
        </Button>
      </AccountSessionSection>
      <Separator />
      <AccountDangerSection>
        <Button variant="destructive" disabled>
          Delete account
        </Button>
      </AccountDangerSection>
    </div>
  );
}
