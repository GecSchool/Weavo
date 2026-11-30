import { useEffect, useRef, useState, type CSSProperties } from "react";
import { Skeleton } from "@/shared/components/ui/Skeleton";
import { Icon } from "@/shared/components/ui/Icon";
import { divider } from "@/shared/components/workspaceStyles";
import { Table } from "@/shared/components/ui/Table";
import { readableDate } from "@/shared/model/readableDate";
import { formatScalarValue } from "@/shared/model/formatScalarValue";
import type { ProjectRecord, RecordField } from "../types/records";

export function RecordsTable({
  fields,
  items,
  onOpen,
  loadingLabel,
}: {
  fields: RecordField[];
  items: ProjectRecord[];
  onOpen: (id: number) => void;
  loadingLabel?: string;
}) {
  const viewport = useRef<HTMLDivElement>(null);
  const table = useRef<HTMLTableElement>(null);
  const [overflows, setOverflows] = useState(false);

  useEffect(() => {
    const container = viewport.current;
    const content = table.current;
    if (!container || !content || typeof ResizeObserver === "undefined") return;

    const observer = new ResizeObserver(() => {
      setOverflows(container.scrollWidth > container.clientWidth);
    });
    observer.observe(container);
    observer.observe(content);
    return () => observer.disconnect();
  }, []);

  return (
    <div className="grid min-w-0 gap-3">
      {loadingLabel && (
        <p role="status" className="sr-only">
          {loadingLabel}
        </p>
      )}
      {overflows && (
        <p className="m-0 flex items-center gap-1 text-body-xs text-muted-foreground">
          Scroll horizontally to view more fields{" "}
          <Icon name="forward" size="sm" />
        </p>
      )}
      <Table
        ref={table}
        variant="plain"
        className="table-fixed [min-width:calc(var(--record-column-count)*var(--spacing-record-column-compact)+var(--spacing-record-metadata))] md:[min-width:calc(var(--record-column-count)*var(--spacing-record-column)+var(--spacing-record-metadata))]"
        style={{ "--record-column-count": fields.length } as CSSProperties}
        containerProps={{
          ref: viewport,
          tabIndex: overflows ? 0 : undefined,
          role: "region",
          "aria-label": "Published records",
        }}
      >
        <colgroup>
          {fields.map(({ fieldId }) => (
            <col key={fieldId} />
          ))}
          <col className="w-record-source" />
          <col className="w-record-collected" />
        </colgroup>
        <thead className="text-body-xs text-muted-foreground">
          <tr>
            {fields.map(({ fieldId, displayName }) => (
              <th
                key={fieldId}
                scope="col"
                className="px-0 py-3 pr-4 font-normal wrap-anywhere"
              >
                {displayName}
              </th>
            ))}
            <th scope="col" className="px-0 py-3 pr-4 font-normal">
              Source URL
            </th>
            <th scope="col" className="px-0 py-3 pr-4 font-normal">
              Collected
            </th>
          </tr>
        </thead>
        <tbody
          aria-hidden={loadingLabel ? true : undefined}
          className={loadingLabel ? undefined : "motion-safe:animate-fade-in"}
        >
          {loadingLabel
            ? Array.from({ length: 3 }, (_, row) => (
                <tr key={row} className={divider}>
                  {Array.from({ length: fields.length + 2 }, (_, column) => (
                    <td key={column} className="py-4 pr-4">
                      <Skeleton className="w-3/4" />
                    </td>
                  ))}
                </tr>
              ))
            : items.map((item) => (
                <tr key={item.id} className={divider}>
                  {fields.map(({ fieldId, apiName }, column) => {
                    const value = formatScalarValue(item.values[apiName]);
                    return (
                      <td key={fieldId} className="py-4 pr-4 align-top">
                        {column === 0 ? (
                          <button
                            type="button"
                            aria-label={`View record ${item.id}: ${value}`}
                            className="m-0 max-w-full cursor-pointer rounded-sm border-0 bg-transparent p-0 text-left [font:inherit] text-foreground underline-offset-4 hover:underline focus-visible:underline focus-visible:outline-1 focus-visible:outline-ring"
                            onClick={() => onOpen(item.id)}
                          >
                            <span className="line-clamp-3 wrap-anywhere">
                              {value}
                            </span>
                          </button>
                        ) : (
                          <span className="line-clamp-3 wrap-anywhere">
                            {value}
                          </span>
                        )}
                      </td>
                    );
                  })}
                  <td className="py-4 pr-4 align-top">
                    <span className="line-clamp-3 wrap-anywhere">
                      {item.sourceUrl ?? "—"}
                    </span>
                  </td>
                  <td className="py-4 pr-4 align-top">
                    {readableDate(item.collectedAt)}
                  </td>
                </tr>
              ))}
        </tbody>
      </Table>
    </div>
  );
}
