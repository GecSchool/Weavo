import { recordDetailLinks } from "../model/recordDetail";
import { muted } from "@/shared/components/workspaceStyles";
import { readableDate } from "@/shared/model/readableDate";
import { RetryNotice } from "@/shared/components/RetryNotice";
import type { ReactNode } from "react";
import { Button } from "@/shared/components/ui/Button";
import { Dialog } from "@/shared/components/ui/Dialog";
import { displayRecordValue } from "../model/recordFilters";
import type { ProjectRecord, RecordField } from "../types/records";

export function RecordDetails({
  id,
  fields,
  record,
  error,
  unavailable,
  retry,
  notices,
  onFilterSource,
  close,
}: {
  id: number;
  fields: RecordField[];
  record?: ProjectRecord;
  error?: Error | null;
  unavailable: boolean;
  retry: () => void;
  notices?: ReactNode;
  onFilterSource?: () => void;
  close: () => void;
}) {
  const { source, list } = recordDetailLinks(record, fields);
  const details: Array<[string, ReactNode]> = record
    ? [
        ...fields.map((field): [string, string] => [
          field.display_name,
          displayRecordValue(record.values[field.api_name]),
        ]),
        ["List page URL", list ?? "Not provided"],
        [
          "Source URL",
          source ? (
            <a
              className="text-foreground underline"
              href={source}
              target="_blank"
              rel="noreferrer"
            >
              {record.sourceUrl}
            </a>
          ) : (
            "No direct source URL available."
          ),
        ],
        [
          "Source ID",
          <span key="source-id" className="grid gap-2">
            <span>{record.sourceId}</span>
            {onFilterSource && (
              <Button
                variant="outline"
                className="justify-self-start"
                onClick={onFilterSource}
              >
                Filter by this source
              </Button>
            )}
          </span>,
        ],
        ["Collected", readableDate(record.collectedAt)],
      ]
    : [];
  return (
    <Dialog
      open
      onOpenChange={(open) => {
        if (!open) close();
      }}
      title="Record details"
      description={`Record ID ${id}`}
      className="top-0 right-0 bottom-0 left-auto m-0 box-border h-dvh max-h-dvh w-record-drawer max-w-full rounded-none border-0 border-l backdrop:bg-transparent md:top-workspace-header md:h-[calc(100dvh-var(--spacing-workspace-header))] [box-shadow:none]"
    >
      {notices && <div className="mt-4">{notices}</div>}
      {unavailable ? (
        <p role="alert" className={`${muted} mt-4`}>
          This record is no longer available.
        </p>
      ) : error ? (
        <div className="mt-4">
          <RetryNotice text="We couldn’t load the record." retry={retry} />
        </div>
      ) : !record ? (
        <p className={`${muted} mt-4`} role="status">
          Loading record…
        </p>
      ) : (
        <dl className="m-0 mt-6 grid gap-6">
          {details.map(([name, value], index) => (
            <div className="grid gap-1" key={`${index}:${name}`}>
              <dt className="text-body-xs text-muted-foreground">{name}</dt>
              <dd className="m-0 break-words text-body-sm">{value}</dd>
            </div>
          ))}
        </dl>
      )}
    </Dialog>
  );
}
