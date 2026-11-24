"use client";

import {
  readSessionValue,
  storeSessionValue,
} from "@/shared/model/sessionStorage";
import { useCallback, useMemo, useSyncExternalStore } from "react";

type SourceJobReceipt = {
  sourceId: string;
  jobId: string;
  retryRevision?: number;
};

type DraftReceipt = {
  minRevision: number;
  sourceJobs: SourceJobReceipt[];
  addedSourceIds: string[];
  removals: string[];
  approvalJobId?: string;
};

const empty: DraftReceipt = {
  minRevision: 0,
  sourceJobs: [],
  addedSourceIds: [],
  removals: [],
};
const events = new EventTarget();
const fallback = new Map<string, string>();

function read(key: string) {
  return fallback.get(key) ?? readSessionValue(key);
}

function decode(value: string): DraftReceipt {
  try {
    const receipt = JSON.parse(value) as DraftReceipt | null;
    if (
      receipt &&
      Number.isSafeInteger(receipt.minRevision) &&
      receipt.minRevision >= 0 &&
      Array.isArray(receipt.sourceJobs) &&
      receipt.sourceJobs.every(
        (job) =>
          typeof job?.sourceId === "string" &&
          !!job.sourceId &&
          typeof job.jobId === "string" &&
          !!job.jobId &&
          (job.retryRevision === undefined ||
            (Number.isSafeInteger(job.retryRevision) &&
              job.retryRevision >= 0)),
      ) &&
      (receipt.addedSourceIds === undefined ||
        (Array.isArray(receipt.addedSourceIds) &&
          receipt.addedSourceIds.every((id) => typeof id === "string"))) &&
      Array.isArray(receipt.removals) &&
      receipt.removals.every((id) => typeof id === "string") &&
      (receipt.approvalJobId === undefined ||
        typeof receipt.approvalJobId === "string")
    )
      return { ...receipt, addedSourceIds: receipt.addedSourceIds ?? [] };
  } catch {
    return empty;
  }
  return empty;
}

const emptySnapshot = () => "";

export function useDraftReceipt(
  userId: string | undefined,
  projectId: string,
  analysisId: string,
) {
  const key = userId
    ? `weavo.draft-receipt.${JSON.stringify([userId, projectId, analysisId])}`
    : "";
  const subscribe = useCallback(
    (listener: () => void) => {
      if (!key) return () => {};
      events.addEventListener(key, listener);
      return () => events.removeEventListener(key, listener);
    },
    [key],
  );
  const snapshot = useCallback(() => read(key), [key]);
  const value = useSyncExternalStore(subscribe, snapshot, emptySnapshot);
  const receipt = useMemo(() => decode(value), [value]);
  const update = useCallback(
    (apply: (previous: DraftReceipt) => DraftReceipt) => {
      if (!key) return;
      const next = JSON.stringify(apply(decode(read(key))));
      if (storeSessionValue(key, next)) fallback.delete(key);
      else fallback.set(key, next);
      events.dispatchEvent(new Event(key));
    },
    [key],
  );
  return { receipt, update, ready: !!key };
}
