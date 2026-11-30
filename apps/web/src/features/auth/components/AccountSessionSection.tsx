import type { ReactNode } from "react";
import { muted, sectionTitle } from "@/shared/components/workspaceStyles";

export function AccountSessionSection({ children }: { children: ReactNode }) {
  return (
    <section
      aria-labelledby="session-heading"
      className="grid justify-items-start gap-2"
    >
      <h2 id="session-heading" className={sectionTitle}>
        Session
      </h2>
      <p className={muted}>Sign out of your current session.</p>
      {children}
    </section>
  );
}
