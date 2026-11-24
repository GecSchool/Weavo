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
  return (
    <Table
      variant="plain"
      containerProps={{
        tabIndex: 0,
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
              className="px-0 py-3 pr-8 font-normal whitespace-nowrap"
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
                <td
                  key={field_id}
                  className="max-w-record-drawer py-4 pr-8 align-top break-words"
                >
                  {index === 0 ? (
                    <Button
                      variant="link"
                      aria-label={`Open record ${item.id}`}
                      className="h-auto max-w-full justify-start px-0 text-start whitespace-normal"
                      onClick={() => onOpen(item.id)}
                    >
                      {value}
                    </Button>
                  ) : (
                    value
                  )}
                </td>
              );
            })}
          </tr>
        ))}
      </tbody>
    </Table>
  );
}
