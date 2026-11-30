import type { ReactNode } from "react";
import { Button } from "@/shared/components/ui/Button";
import { sectionTitle } from "@/shared/components/workspaceStyles";

export function ApiKeysSectionFrame({
  children,
  onCreate,
}: {
  children: ReactNode;
  onCreate?: () => void;
}) {
  return (
    <section className="grid gap-3" aria-label="API keys">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <h2 className={sectionTitle}>API keys</h2>
        <Button variant="outline" disabled={!onCreate} onClick={onCreate}>
          Create key
        </Button>
      </div>
      <p className="m-0 text-body-xs text-muted-foreground">
        Read-only keys. Each key is limited to 60 requests per minute.
      </p>
      {children}
      <p className="m-0 text-body-xs text-muted-foreground">
        A key secret is shown only when the key is created. To rotate a key,
        create the replacement, update your integration, then revoke the old
        key.
      </p>
    </section>
  );
}
