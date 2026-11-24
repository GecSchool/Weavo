"use client";

import { useSyncExternalStore } from "react";
import type { RecheckReceipt } from "../types/collection";

const receiptChanges = new EventTarget();
const emptySnapshot = () => "";

function subscribe(listener: () => void) {
  receiptChanges.addEventListener("change", listener);
  return () => receiptChanges.removeEventListener("change", listener);
}

function storageKey(userId: string, projectId: string, sourceId: string) {
  return `weavo.source-recheck.${JSON.stringify([userId, projectId, sourceId])}`;
}

function readSnapshot(key?: string) {
  try {
    return key ? (window.sessionStorage.getItem(key) ?? "") : "";
  } catch {
    return "";
  }
}

function decode(value: string): RecheckReceipt | undefined {
  if (!value) return;
  try {
    const data = JSON.parse(value) as Partial<RecheckReceipt> | null;
    if (
      typeof data?.jobId === "string" &&
      data.jobId &&
      typeof data.analysisId === "string" &&
      data.analysisId
    ) {
      return { jobId: data.jobId, analysisId: data.analysisId };
    }
  } catch {
    return;
  }
}

export function useRecheckReceipt(
  projectId: string,
  sourceId?: string,
  userId?: string,
) {
  const key =
    userId && sourceId ? storageKey(userId, projectId, sourceId) : undefined;
  const snapshot = useSyncExternalStore(
    subscribe,
    () => readSnapshot(key),
    emptySnapshot,
  );

  function remember(targetSourceId: string, receipt: RecheckReceipt) {
    if (!userId) return;
    try {
      window.sessionStorage.setItem(
        storageKey(userId, projectId, targetSourceId),
        JSON.stringify(receipt),
      );
    } catch {
      return;
    }
    receiptChanges.dispatchEvent(new Event("change"));
  }

  return { receipt: decode(snapshot), remember };
}
