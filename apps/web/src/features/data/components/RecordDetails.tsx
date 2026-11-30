import { Skeleton } from "@/shared/components/ui/Skeleton";
import { recordDetailLinks } from "../model/recordDetail";
import { muted } from "@/shared/components/workspaceStyles";
import { readableDate } from "@/shared/model/readableDate";
import { RetryNotice } from "@/shared/components/RetryNotice";
import type { ReactNode } from "react";
import { Drawer } from "@/shared/components/ui/Drawer";
import { formatScalarValue } from "@/shared/model/formatScalarValue";
import type { ProjectRecord, RecordField } from "../types/records";

export function RecordDetails({
  id,
  fields,
  record,
  error,
  unavailable,
  retry,
  notices,
  close,
  open,
  onExitComplete,
}: {
  id: number;
  fields: RecordField[];
  record?: ProjectRecord;
  error?: Error | null;
  unavailable: boolean;
  retry: () => void;
  notices?: ReactNode;
  close: () => void;
  open: boolean;
  onExitComplete: () => void;
}) {
  const { source, list } = recordDetailLinks(record, fields);
  const details: Array<[string, ReactNode]> = [
    ...fields.map((field): [string, string] => [
      field.displayName,
      formatScalarValue(record?.values[field.apiName]),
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
          {record?.sourceUrl}
        </a>
      ) : (
        "No direct source URL available."
      ),
    ],
    ["Collected", readableDate(record?.collectedAt ?? null)],
  ];
  return (
    <Drawer
      open={open}
      onExitComplete={onExitComplete}
      onOpenChange={(open) => {
        if (!open) close();
      }}
      title="Record details"
      description={`Record ID ${id}`}
      variant="record"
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
      ) : (
        <>
          {!record && (
            <p role="status" className="sr-only">
              Loading record…
            </p>
          )}
          <dl className="m-0 mt-6 grid min-w-0 grid-cols-[minmax(0,1fr)] gap-5">
            {details.map(([name, value], index) => (
              <div
                className="grid min-h-16 min-w-0 content-start gap-1"
                key={`${index}:${name}`}
              >
                <dt className="wrap-anywhere text-body-xs text-muted-foreground">
                  {name}
                </dt>
                <dd className="m-0 wrap-anywhere text-body-sm">
                  {record ? (
                    value
                  ) : (
                    <div className="flex h-[1lh] items-center">
                      <Skeleton variant="text" className="w-2/3" />
                    </div>
                  )}
                </dd>
              </div>
            ))}
          </dl>
        </>
      )}
    </Drawer>
  );
}
