import type { ReactNode } from "react";
import { muted, pageTitle, workspaceTitle } from "./workspaceStyles";

export function PageHeading({
  title,
  description,
  eyebrow,
  action,
  prominent = false,
}: {
  title: string;
  description?: string;
  eyebrow?: ReactNode;
  action?: ReactNode;
  prominent?: boolean;
}) {
  const heading = (
    <h1 className={prominent ? workspaceTitle : pageTitle}>{title}</h1>
  );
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
      {description && (
        <p
          className={
            prominent ? "m-0 text-body-sm-relaxed text-muted-foreground" : muted
          }
        >
          {description}
        </p>
      )}
    </header>
  );
}
