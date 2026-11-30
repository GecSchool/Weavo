import type { ReactNode } from "react";
import { OperationProgressBar } from "./OperationProgressBar";

export function OperationProgress({
  title,
  headingId,
  context,
  description,
  showIndicator = true,
  actions,
}: {
  title: string;
  headingId?: string;
  context?: ReactNode;
  description: string;
  showIndicator?: boolean;
  actions?: ReactNode;
}) {
  const Heading = headingId ? "h2" : "h1";

  return (
    <section className="grid w-full min-w-0 gap-4 rounded-lg bg-background p-5 text-foreground ring-1 ring-inset ring-border sm:p-6">
      <div className="grid gap-2">
        <Heading id={headingId} className="m-0 text-auth-heading">
          {title}
        </Heading>
        {context && (
          <div className="min-w-0 wrap-anywhere text-label-sm text-muted-foreground">
            {context}
          </div>
        )}
      </div>
      <div aria-hidden="true" className="h-1">
        {showIndicator && <OperationProgressBar />}
      </div>
      <p
        role="status"
        className="m-0 text-body-sm leading-body-sm text-muted-foreground"
      >
        {description}
      </p>
      {actions}
    </section>
  );
}
