import { LoadingPlaceholder } from "@/shared/components/LoadingPlaceholder";
import { Skeleton } from "@/shared/components/ui/Skeleton";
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
      placement="drawer"
      drawerVariant="record"
      className="rounded-none"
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
        <LoadingPlaceholder label="Loading record…" className="mt-6">
          <div className="grid gap-6">
            {Array.from({ length: 3 }, (_, index) => (
              <div key={index} className="grid gap-1">
                <Skeleton className="h-4 w-1/3" />
                <Skeleton className="h-4 w-3/4" />
              </div>
            ))}
          </div>
        </LoadingPlaceholder>
      ) : (
        <>
          <dl className="m-0 mt-6 grid min-w-0 grid-cols-[minmax(0,1fr)] gap-6">
            {details.map(([name, value], index) => (
              <div className="grid min-w-0 gap-1" key={`${index}:${name}`}>
                <dt className="wrap-anywhere text-body-xs text-muted-foreground">
                  {name}
                </dt>
                <dd className="m-0 wrap-anywhere text-body-sm">{value}</dd>
              </div>
            ))}
          </dl>
          {onFilterSource && (
            <div className="border-0 border-t border-solid border-border pt-4">
              <Button variant="ghost" size="sm" onClick={onFilterSource}>
                Filter by this source
              </Button>
            </div>
          )}
        </>
      )}
    </Dialog>
  );
}
