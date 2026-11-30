import { sourceTable } from "@/shared/components/workspaceStyles";
import { readableDate } from "@/shared/model/readableDate";
import { Skeleton } from "@/shared/components/ui/Skeleton";
import { Table } from "@/shared/components/ui/Table";
import type { ProjectSource } from "../types/projectApi";
import { StatusText } from "./StatusText";

const columns = ["Source", "Status", "API version", "Last successful result"];

export function CollectionSourcesTable({
  sources,
  version,
  label,
  versionLoading,
  versionUnavailable,
}: {
  sources?: ProjectSource[];
  version?: number | null;
  label?: string;
  versionLoading?: boolean;
  versionUnavailable?: boolean;
}) {
  return (
    <>
      {label && (
        <p role="status" className="sr-only">
          {label}
        </p>
      )}
      {versionLoading && (
        <p role="status" className="sr-only">
          Loading API version…
        </p>
      )}
      <Table variant="plain" role="table" className={sourceTable.frame}>
        <thead role="rowgroup" className={sourceTable.head}>
          <tr role="row">
            {columns.map((column, index) => (
              <th
                key={column}
                role="columnheader"
                scope="col"
                className={`p-2 font-normal ${index === 0 ? "lg:w-2/5" : ""}`}
              >
                {column}
              </th>
            ))}
          </tr>
        </thead>
        <tbody
          role="rowgroup"
          className={`${sourceTable.body} ${sources ? "motion-safe:animate-fade-in" : ""}`}
          aria-hidden={!sources || undefined}
        >
          {sources
            ? sources.map((source) => (
                <tr key={source.id} role="row" className={sourceTable.row}>
                  <td role="cell" className={sourceTable.source}>
                    {source.listUrl}
                  </td>
                  <td role="cell" className={sourceTable.cell}>
                    <span aria-hidden="true" className={sourceTable.label}>
                      Status
                    </span>
                    <StatusText status={source.status} />
                  </td>
                  <td role="cell" className={sourceTable.cell}>
                    <span aria-hidden="true" className={sourceTable.label}>
                      API version
                    </span>
                    {versionLoading ? (
                      <Skeleton className="w-12" />
                    ) : versionUnavailable ? (
                      "Unavailable"
                    ) : version == null ? (
                      "—"
                    ) : (
                      `v${version}`
                    )}
                  </td>
                  <td role="cell" className={sourceTable.cell}>
                    <span aria-hidden="true" className={sourceTable.label}>
                      Last successful result
                    </span>
                    {readableDate(source.lastSuccessAt)}
                  </td>
                </tr>
              ))
            : [0, 1].map((row) => (
                <tr key={row} role="row" className={sourceTable.row}>
                  <td role="cell" className={sourceTable.source}>
                    <Skeleton className="w-3/4 max-w-48" />
                  </td>
                  {["w-16", "w-12", "w-32"].map((width, index) => (
                    <td key={width} role="cell" className={sourceTable.cell}>
                      <span className={sourceTable.label}>
                        {columns[index + 1]}
                      </span>
                      <Skeleton className={`max-w-full ${width}`} />
                    </td>
                  ))}
                </tr>
              ))}
        </tbody>
      </Table>
    </>
  );
}
