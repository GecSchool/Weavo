import type { ReactNode } from "react";
import { divider } from "@/shared/components/workspaceStyles";

export function CollectionSourceResultRow({
  detail,
  status,
}: {
  detail: ReactNode;
  status: ReactNode;
}) {
  return (
    <div
      className={`${divider} grid gap-3 py-4 sm:grid-cols-[minmax(0,1fr)_auto]`}
    >
      <div className="grid min-w-0 content-start gap-1">{detail}</div>
      <div className="grid content-start justify-items-start gap-2 sm:justify-items-end">
        {status}
      </div>
    </div>
  );
}
