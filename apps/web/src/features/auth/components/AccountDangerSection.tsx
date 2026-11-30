import type { ReactNode } from "react";
import { muted, sectionTitle } from "@/shared/components/workspaceStyles";

export function AccountDangerSection({ children }: { children: ReactNode }) {
  return (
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
      {children}
    </section>
  );
}
