import Link from "next/link";
import { buttonClasses } from "@/shared/components/ui/Button";
import { WorkspaceShell } from "@/shared/components/WorkspaceShell";
const muted = "m-0 text-body-sm leading-body-sm text-muted-foreground";

export function AccountDeletionReceipt() {
  return (
    <WorkspaceShell title="Account">
      <div className="grid justify-items-start gap-4">
        <p className="m-0 text-body-xs text-muted-foreground">
          ACCOUNT DELETION
        </p>
        <h1 className="m-0 text-auth-heading leading-auth-heading font-semibold">
          Your request was received
        </h1>
        <p className="m-0 text-body-sm" role="status">
          Your account deletion request has been received. Related data cleanup
          will continue in stages.
        </p>
        <p className={muted}>Your session has ended.</p>
        <Link
          href="/login"
          className={buttonClasses({ className: "no-underline" })}
        >
          Back to sign in
        </Link>
      </div>
    </WorkspaceShell>
  );
}
