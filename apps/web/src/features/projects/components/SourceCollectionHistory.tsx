import { LoadingTable } from "@/shared/components/LoadingTable";
import { RetryNotice } from "@/shared/components/RetryNotice";
import { Table } from "@/shared/components/ui/Table";
import {
  divider,
  muted,
  sectionTitle,
} from "@/shared/components/workspaceStyles";
import { readableDate } from "@/shared/model/readableDate";
import { sourceResultStatus } from "../model/collectionStatus";
import type { JobSource, ProjectJob } from "../types/collection";
import { StatusText } from "./StatusText";

export function SourceCollectionHistory({
  history,
  loading,
  failed,
  retry,
}: {
  history: { job: ProjectJob; result: JobSource }[];
  loading: boolean;
  failed: boolean;
  retry: () => void;
}) {
  return (
    <section
      className={`${divider} grid gap-3 pt-6`}
      aria-label="Recent collections"
    >
      <h2 className={sectionTitle}>Recent collections</h2>
      <p className={muted}>
        Counts reflect each collection and do not establish why a result is
        empty.
      </p>
      {failed ? (
        <RetryNotice
          text="We couldn’t load the collection history."
          retry={retry}
        />
      ) : loading ? (
        <LoadingTable
          label="Loading collections…"
          columns={[
            "Collection time",
            "List items",
            "Successful extractions",
            "Result",
          ]}
        />
      ) : history.length ? (
        <Table variant="plain">
          <thead className="text-body-xs text-muted-foreground">
            <tr>
              {[
                "Collection time",
                "List items",
                "Successful extractions",
                "Result",
              ].map((label) => (
                <th className="px-2 py-3 font-normal" key={label}>
                  {label}
                </th>
              ))}
            </tr>
          </thead>
          <tbody>
            {history.map(({ job, result }) => (
              <tr key={job.id} className={divider}>
                <td className="p-2">{readableDate(job.createdAt)}</td>
                <td className="p-2">{result.listItemCount ?? "—"}</td>
                <td className="p-2">
                  {result.normalExtractedRecordCount ?? "—"}
                </td>
                <td className="p-2">
                  <StatusText status={sourceResultStatus(result)} />
                </td>
              </tr>
            ))}
          </tbody>
        </Table>
      ) : (
        <p className={muted}>No collections yet.</p>
      )}
    </section>
  );
}
