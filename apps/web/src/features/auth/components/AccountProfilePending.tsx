import { Button } from "@/shared/components/ui/Button";
import { Skeleton } from "@/shared/components/ui/Skeleton";
import { sectionTitle } from "@/shared/components/workspaceStyles";

export function AccountProfilePending() {
  return (
    <section className="grid gap-4">
      <h2 className={sectionTitle}>Profile</h2>
      <p role="status" className="sr-only">
        Loading profile…
      </p>
      <dl className="m-0 grid gap-1">
        <dt className="text-body-xs text-muted-foreground">Email</dt>
        <dd className="m-0">
          <Skeleton className="h-4 w-48 max-w-full" />
        </dd>
      </dl>
      <div className="mt-4 grid w-full max-w-profile-name justify-items-start gap-3">
        <div className="grid w-full gap-2">
          <p className="m-0 text-label-sm">Name</p>
          <Skeleton className="h-9 w-full" />
        </div>
        <Button variant="outline" disabled>
          Save name
        </Button>
      </div>
    </section>
  );
}
