import { readableDate } from "@/shared/model/readableDate";
import { divider } from "@/shared/components/workspaceStyles";
import { Table } from "@/shared/components/ui/Table";
import { Skeleton } from "@/shared/components/ui/Skeleton";
import { Button } from "@/shared/components/ui/Button";
import type { ProjectApiKey } from "../types/apiKeys";

export function ApiKeysTable(
  props:
    | { loading: true }
    | {
        loading?: false;
        items: ProjectApiKey[];
        onRevoke: (key: ProjectApiKey) => void;
      },
) {
  return (
    <>
      {props.loading && (
        <p role="status" className="sr-only">
          Loading API keys…
        </p>
      )}
      <Table variant="plain" className="table-fixed">
        <colgroup>
          <col />
          <col />
          <col className="w-20" />
        </colgroup>
        <thead className="text-body-xs text-muted-foreground">
          <tr>
            <th className="py-3 font-normal" scope="col">
              Key name
            </th>
            <th className="py-3 font-normal" scope="col">
              Last used
            </th>
            <th scope="col">
              <span className="sr-only">Actions</span>
            </th>
          </tr>
        </thead>
        <tbody
          aria-hidden={props.loading || undefined}
          className={props.loading ? undefined : "motion-safe:animate-fade-in"}
        >
          {props.loading
            ? [0, 1].map((row) => (
                <tr key={row} className={divider}>
                  <td className="py-4 pr-3">
                    <Skeleton className="w-3/4" />
                  </td>
                  <td className="py-4">
                    <Skeleton className="w-2/3" />
                  </td>
                  <td className="py-4">
                    <Skeleton className="ml-auto w-12" />
                  </td>
                </tr>
              ))
            : props.items.map((key) => (
                <tr key={key.id} className={divider}>
                  <th className="break-all py-4 pr-3 font-medium" scope="row">
                    {key.name}
                  </th>
                  <td className="py-4 text-muted-foreground">
                    {key.lastUsedAt ? readableDate(key.lastUsedAt) : "Unknown"}
                  </td>
                  <td className="text-right">
                    <Button
                      size="sm"
                      variant="ghost"
                      aria-label={`Revoke ${key.name}`}
                      onClick={() => props.onRevoke(key)}
                    >
                      Revoke
                    </Button>
                  </td>
                </tr>
              ))}
        </tbody>
      </Table>
    </>
  );
}
