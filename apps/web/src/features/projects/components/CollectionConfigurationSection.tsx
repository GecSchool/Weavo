import type { ReactNode } from "react";
import { muted, sectionTitle } from "@/shared/components/workspaceStyles";

export function CollectionConfigurationSection({
  children,
  activeHint,
  status,
}: {
  children: ReactNode;
  activeHint?: boolean;
  status?: ReactNode;
}) {
  return (
    <section className="grid gap-4">
      <h2 className={sectionTitle}>Current configuration</h2>
      <p className={muted}>These settings are currently used for collection.</p>
      {children}
      <p className={muted}>
        Changes are saved as a separate draft.
        {activeHint && " The active API stays available while you review."}
      </p>
      {status}
    </section>
  );
}
