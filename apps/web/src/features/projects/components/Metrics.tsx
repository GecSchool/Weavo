import type { ReactNode } from "react";

export function Metrics({
  values,
  prominent = false,
}: {
  values: Array<[string, ReactNode]>;
  prominent?: boolean;
}) {
  return (
    <dl className="m-0 grid grid-cols-2 gap-4 sm:grid-cols-3">
      {values.map(([label, value]) => (
        <div className="grid gap-1" key={label}>
          <dt
            className={`text-muted-foreground ${prominent ? "text-body-xs-relaxed" : "text-body-xs"}`}
          >
            {label}
          </dt>
          <dd
            className={`m-0 break-words ${prominent ? "text-stat-value" : "text-body-sm"}`}
          >
            {value}
          </dd>
        </div>
      ))}
    </dl>
  );
}
