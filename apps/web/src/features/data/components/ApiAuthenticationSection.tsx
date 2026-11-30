import type { ReactNode } from "react";
import { muted, subsectionTitle } from "@/shared/components/workspaceStyles";

export function ApiAuthenticationSection({
  children,
}: {
  children: ReactNode;
}) {
  return (
    <section className="grid gap-3" aria-label="Authenticate your request">
      <div className="grid gap-1">
        <h2 className={subsectionTitle}>Authenticate your request</h2>
        <p className={muted}>
          Send a read-only project key using the X-API-Key header.
        </p>
      </div>
      {children}
    </section>
  );
}
