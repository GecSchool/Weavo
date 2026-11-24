import type { ReactNode } from "react";

export function Metrics({ values }: { values: Array<[string, ReactNode]> }) {
  return (
    <dl className="m-0 grid grid-cols-2 gap-4 sm:grid-cols-3">
      {values.map(([label, value]) => (
        <div className="grid gap-1" key={label}>
          <dt className="text-body-xs text-muted-foreground">{label}</dt>
          <dd className="m-0 break-words text-body-sm">{value}</dd>
        </div>
      ))}
    </dl>
  );
}
