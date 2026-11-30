"use client";

import { formatScalarValue } from "@/shared/model/formatScalarValue";

import { useState } from "react";
import { Button } from "@/shared/components/ui/Button";
import { Icon } from "@/shared/components/ui/Icon";
import { Skeleton } from "@/shared/components/ui/Skeleton";
import { muted } from "./reviewStyles";

export function ResponseSamples({
  label,
  fields,
  records,
  loadingLabel,
}: {
  label: string;
  fields: { fieldId: string; apiName: string }[];
  records?: Record<string, unknown>[];
  loadingLabel: string;
}) {
  const [selection, setSelection] = useState(0);
  const sampleCount = Math.min(records?.length ?? 0, 3);
  const index = selection < sampleCount ? selection : 0;
  const sample = records?.[index];

  if (records?.length === 0) {
    return <p className={muted}>No sample records are available.</p>;
  }

  return (
    <div
      className="grid min-w-0 gap-3"
      role="group"
      aria-label={`${label} samples`}
    >
      {!records && (
        <p role="status" className="sr-only">
          {loadingLabel}
        </p>
      )}
      <dl
        className="m-0 grid min-w-0 gap-3"
        aria-live={records ? "polite" : undefined}
      >
        {fields.map(({ fieldId, apiName }) => {
          const value =
            sample && Object.hasOwn(sample, apiName)
              ? sample[apiName]
              : undefined;
          const display =
            typeof value === "string" ||
            typeof value === "number" ||
            typeof value === "boolean" ||
            value === null
              ? formatScalarValue(value)
              : "—";
          return (
            <div
              key={fieldId}
              className="grid min-h-16 min-w-0 content-start gap-1"
            >
              <dt className="wrap-anywhere text-body-xs text-muted-foreground">
                {apiName}
              </dt>
              <dd className="m-0 wrap-anywhere text-body-sm">
                {records ? (
                  display
                ) : (
                  <Skeleton className="h-3 w-36 max-w-full" />
                )}
              </dd>
            </div>
          );
        })}
      </dl>
      {records && (
        <div className="flex min-h-size-control-sm flex-wrap items-center gap-2">
          <p className="m-0 text-body-xs text-muted-foreground">
            {sampleCount < records.length
              ? `Sample · ${sampleCount} of ${records.length} valid records`
              : `Sample · ${records.length} valid ${records.length === 1 ? "record" : "records"}`}
          </p>
          {sampleCount > 1 && (
            <Button
              variant="ghost"
              size="sm"
              className="gap-1 px-2 text-muted-foreground"
              aria-label={`Next sample · ${label}`}
              onClick={() => setSelection((index + 1) % sampleCount)}
            >
              {index + 1} / {sampleCount}
              <Icon name="chevron-right" size="sm" />
            </Button>
          )}
        </div>
      )}
    </div>
  );
}
