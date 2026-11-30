import type { ReactNode } from "react";
import { sectionTitle } from "@/shared/components/workspaceStyles";

export function ProjectNotificationsSection({
  children,
}: {
  children: ReactNode;
}) {
  return (
    <section
      className="grid justify-items-start gap-3"
      aria-label="Notifications"
    >
      <h2 className={sectionTitle}>Notifications</h2>
      {children}
    </section>
  );
}
