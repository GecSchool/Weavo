import type { ReactNode } from "react";
import { dashboardTitle, muted } from "./workspaceStyles";

export function PageHeading({
  title,
  description,
  eyebrow,
  action,
}: {
  title: string;
  description?: string;
  eyebrow?: ReactNode;
  action?: ReactNode;
}) {
  const heading = <h1 className={dashboardTitle}>{title}</h1>;
  return (
    <header className="grid gap-2">
      {eyebrow}
      {action ? (
        <div className="flex flex-wrap items-start justify-between gap-3">
          {heading}
          {action}
        </div>
      ) : (
        heading
      )}
      {description && <p className={muted}>{description}</p>}
    </header>
  );
}
