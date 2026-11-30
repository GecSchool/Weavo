import type { ReactNode } from "react";

export function Metrics({
  values,
  prominent = false,
}: {
  values: Array<[string, ReactNode]>;
  prominent?: boolean;
}) {
  return (
    <dl
      className={`m-0 grid grid-cols-2 gap-4 sm:grid-cols-3 ${prominent ? "lg:min-h-dashboard-summary lg:max-w-dashboard-summary-width lg:items-center" : ""}`}
    >
      {values.map(([label, value]) => (
        <div className="grid min-w-0 gap-1" key={label}>
          <dt
            className={`text-muted-foreground ${prominent ? "text-body-xs-relaxed" : "text-body-xs"}`}
          >
            {label}
          </dt>
          <dd
            className={`m-0 min-w-0 break-words ${prominent ? "text-stat-value" : "text-body-sm"}`}
          >
            {value}
          </dd>
        </div>
      ))}
    </dl>
  );
}
