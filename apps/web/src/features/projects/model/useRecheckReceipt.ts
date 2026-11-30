"use client";

import {
  useSessionSnapshot,
  writeSessionSnapshot,
} from "@/shared/model/useSessionSnapshot";
import type { RecheckReceipt } from "../types/projectApi";

function storageKey(userId: string, projectId: string, sourceId: string) {
  return `weavo.source-recheck.${JSON.stringify([userId, projectId, sourceId])}`;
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
  const key = userId && sourceId ? storageKey(userId, projectId, sourceId) : "";
  const snapshot = useSessionSnapshot(key);

  function remember(targetSourceId: string, receipt: RecheckReceipt) {
    if (!userId) return;
    writeSessionSnapshot(
      storageKey(userId, projectId, targetSourceId),
      JSON.stringify(receipt),
    );
  }

  return { receipt: decode(snapshot), remember };
}
