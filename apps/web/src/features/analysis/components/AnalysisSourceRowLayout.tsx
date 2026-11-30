import type { ReactNode } from "react";

export function AnalysisSourceRowLayout({
  label,
  status,
  actions,
  hidden,
  busy,
}: {
  label: ReactNode;
  status: ReactNode;
  actions?: ReactNode;
  hidden?: boolean;
  busy?: boolean;
}) {
  return (
    <div
      aria-hidden={hidden}
      aria-busy={busy}
      className="grid min-h-analysis-source-row min-w-0 gap-x-5 gap-y-2 border-0 border-t border-solid border-border py-4 lg:grid-cols-[minmax(0,46fr)_minmax(0,18fr)_minmax(0,36fr)] lg:items-center"
    >
      <div className="min-w-0 text-body-sm [&_a]:no-underline [&_a:hover]:underline">
        {label}
      </div>
      <div>{status}</div>
      <div className="flex flex-wrap items-center gap-2 lg:justify-end">
        {actions}
      </div>
    </div>
  );
}
