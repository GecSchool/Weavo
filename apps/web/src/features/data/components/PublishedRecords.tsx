import { useState } from "react";
import { recordIdField } from "../model/recordFilters";
import { muted, sectionTitle } from "@/shared/components/workspaceStyles";
import { RetryNotice } from "@/shared/components/RetryNotice";
import type { ReactNode } from "react";
import type { ActiveSchema } from "@/features/projects/types/activeSchema";
import type { ProjectDetails } from "@/features/projects/types/projectApi";
import { Button } from "@/shared/components/ui/Button";
import { useProjectRecords } from "../model/useProjectRecords";
import { RecordControls } from "./RecordControls";
import { RecordDetails } from "./RecordDetails";
import { RecordsTable } from "./RecordsTable";

export function PublishedRecords({
  projectId,
  schema,
  project,
  refreshSchema,
  metadataNotice,
}: {
  projectId: string;
  schema: ActiveSchema;
  project?: ProjectDetails;
  refreshSchema: () => void;
  metadataNotice?: ReactNode;
}) {
  const records = useProjectRecords(projectId, schema, project, refreshSchema);
  const {
    visible,
    criteria,
    cursorRestarted,
    openRecordId,
    hasRecords,
    showControls,
  } = records;
  const [closingRecord, setClosingRecord] = useState<number>();
  const fields = records.fieldsInOrder;
  const visibleFields = records.selectedFields;
  const tableFields = visibleFields.length ? visibleFields : [recordIdField];
  const listError = visible.isError && (
    <RetryNotice text={records.listErrorMessage} retry={records.retryList} />
  );
  return (
    <>
      {openRecordId === undefined && metadataNotice}
      {showControls && (
        <RecordControls
          fields={fields}
          filters={criteria.filters}
          sort={criteria.sort}
          selected={criteria.fields}
          onFilters={records.filters}
          onSort={records.sort}
          onFields={records.fields}
        />
      )}
      {cursorRestarted && !visible.isPending && !records.obsolete && (
        <p className={muted} role="status">
          {visible.isSuccess
            ? "The dataset changed. Results restarted from the first page."
            : "The dataset changed. Retry to load the first page."}
        </p>
      )}
      {records.obsolete ? (
        <RetryNotice
          text="This API version has ended. Check the current schema to load records again."
          retry={refreshSchema}
        />
      ) : visible.isError ? (
        openRecordId === undefined && listError
      ) : !visible.isPending && !hasRecords ? (
        <section className="grid gap-2">
          <h2 className={sectionTitle}>
            {criteria.filters.length ? "No matching records" : "No records yet"}
          </h2>
          <p className={muted}>
            {criteria.filters.length
              ? "Try changing or removing a filter."
              : "No records are published in this project yet."}
          </p>
        </section>
      ) : (
        <>
          <RecordsTable
            fields={tableFields}
            items={visible.data?.records ?? []}
            onOpen={(id) => {
              setClosingRecord(undefined);
              records.setRecordId(id);
            }}
            loadingLabel={
              visible.isPending
                ? cursorRestarted
                  ? "The dataset changed. Loading the first page…"
                  : "Loading records…"
                : undefined
            }
          />
          {visible.data?.nextCursor && (
            <Button
              className="justify-self-end"
              variant="outline"
              disabled={visible.isFetching}
              onClick={records.next}
            >
              Next results
            </Button>
          )}
          {hasRecords && (
            <p className="m-0 text-body-xs text-muted-foreground">
              Null differs from an empty string. Records from different sources
              are kept separate.
            </p>
          )}
        </>
      )}
      {openRecordId !== undefined && (
        <RecordDetails
          id={openRecordId}
          fields={fields}
          record={records.detail.data}
          error={records.detail.error}
          unavailable={records.cannotFindRecord}
          retry={records.retryDetail}
          notices={
            (metadataNotice || listError) && (
              <div className="grid gap-4">
                {metadataNotice}
                {listError}
              </div>
            )
          }
          open={closingRecord !== openRecordId}
          close={() => setClosingRecord(openRecordId)}
          onExitComplete={() => {
            records.setRecordId(undefined);
            setClosingRecord(undefined);
          }}
        />
      )}
    </>
  );
}
