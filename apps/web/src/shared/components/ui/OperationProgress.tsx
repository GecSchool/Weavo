import type { ReactNode } from "react";

export function OperationProgress({
  title,
  context,
  description,
}: {
  title: string;
  context?: ReactNode;
  description: string;
}) {
  return (
    <section className="grid w-full min-w-0 gap-4 rounded-lg bg-primary p-5 text-primary-foreground sm:p-6">
      <div className="grid gap-2">
        <h1 className="m-0 text-auth-heading">{title}</h1>
        {context && (
          <div className="min-w-0 wrap-anywhere text-label-sm opacity-85">
            {context}
          </div>
        )}
      </div>
      <div
        aria-hidden="true"
        className="h-1.5 overflow-hidden rounded-full bg-primary-foreground/20"
      >
        <div className="h-full w-1/3 rounded-full bg-primary-foreground motion-safe:animate-operation-progress" />
      </div>
      <p role="status" className="m-0 text-body-sm leading-body-sm opacity-85">
        {description}
      </p>
    </section>
  );
}
