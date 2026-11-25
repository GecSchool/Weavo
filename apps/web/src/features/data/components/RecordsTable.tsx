import { useEffect, useRef, useState, type CSSProperties } from "react";
import { Icon } from "@/shared/components/ui/Icon";
import { divider } from "@/shared/components/workspaceStyles";
import { Table } from "@/shared/components/ui/Table";
import { Button } from "@/shared/components/ui/Button";
import { displayRecordValue } from "../model/recordFilters";
import type { ProjectRecord, RecordField } from "../types/records";

export function RecordsTable({
  fields,
  items,
  onOpen,
}: {
  fields: RecordField[];
  items: ProjectRecord[];
  onOpen: (id: number) => void;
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
      {overflows && (
        <p className="m-0 flex items-center gap-1 text-body-xs text-muted-foreground">
          Scroll horizontally to view more fields{" "}
          <Icon name="forward" size="sm" />
        </p>
      )}
      <Table
        ref={table}
        variant="plain"
        className="table-fixed [min-width:calc(var(--record-column-count)*var(--spacing-record-column-compact))] md:[min-width:calc(var(--record-column-count)*var(--spacing-record-column))]"
        style={{ "--record-column-count": fields.length } as CSSProperties}
        containerProps={{
          ref: viewport,
          tabIndex: overflows ? 0 : undefined,
          role: "region",
          "aria-label": "Published records",
        }}
      >
        <thead className="text-body-xs text-muted-foreground">
          <tr>
            {fields.map(({ field_id, display_name }) => (
              <th
                key={field_id}
                scope="col"
                className="px-0 py-3 pr-4 font-normal wrap-anywhere"
              >
                {display_name}
              </th>
            ))}
          </tr>
        </thead>
        <tbody>
          {items.map((item) => (
            <tr key={item.id} className={divider}>
              {fields.map(({ field_id, api_name }, index) => {
                const value = displayRecordValue(item.values[api_name]);
                return (
                  <td key={field_id} className="py-4 pr-4 align-top">
                    {index === 0 ? (
                      <Button
                        variant="link"
                        aria-label={`Open record ${item.id}`}
                        className="h-auto max-w-full justify-start px-0 text-start whitespace-normal"
                        onClick={() => onOpen(item.id)}
                      >
                        <span className="line-clamp-3 wrap-anywhere">
                          {value}
                        </span>
                      </Button>
                    ) : (
                      <span className="line-clamp-3 wrap-anywhere">
                        {value}
                      </span>
                    )}
                  </td>
                );
              })}
            </tr>
          ))}
        </tbody>
      </Table>
    </div>
  );
}
