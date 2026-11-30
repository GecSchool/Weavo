import { LoadingPlaceholder } from "./LoadingPlaceholder";
import { Skeleton } from "./ui/Skeleton";
import { Table } from "./ui/Table";

export function LoadingTable({
  label,
  columns,
  rows = 3,
}: {
  label: string;
  columns: number | readonly (string | null)[];
  rows?: number;
}) {
  const headings =
    typeof columns === "number"
      ? Array.from({ length: columns }, () => null)
      : columns;
  return (
    <LoadingPlaceholder label={label}>
      <Table variant="lined" className="table-fixed">
        <thead className="text-body-xs">
          <tr>
            {headings.map((heading, index) => (
              <th key={index} scope="col" className="font-normal">
                {heading ?? <Skeleton className="w-2/3" />}
              </th>
            ))}
          </tr>
        </thead>
        <tbody>
          {Array.from({ length: rows }, (_, row) => (
            <tr key={row}>
              {headings.map((_, column) => (
                <td key={column}>
                  <Skeleton className="w-3/4" />
                </td>
              ))}
            </tr>
          ))}
        </tbody>
      </Table>
    </LoadingPlaceholder>
  );
}
