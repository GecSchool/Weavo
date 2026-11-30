import type { AnalysisSnapshot } from "../types/analysis";
import { validationMatches } from "./analysisValidation";

export function analysisCanApprove({
  snapshot,
  receiptReady,
  currentMetadata,
  refreshUnavailable,
  removalReady,
  removalOnly,
  pending,
  retryRunning,
  busy,
}: {
  snapshot: AnalysisSnapshot | undefined;
  receiptReady: boolean;
  currentMetadata: boolean;
  refreshUnavailable: boolean;
  removalReady: boolean;
  removalOnly: boolean;
  pending: boolean;
  retryRunning: boolean;
  busy: boolean;
}) {
  return (
    receiptReady &&
    currentMetadata &&
    !refreshUnavailable &&
    removalReady &&
    !pending &&
    !retryRunning &&
    !snapshot?.approval_block &&
    (!snapshot?.rule_changes ||
      snapshot.rule_changes.revision === snapshot.candidate_revision) &&
    !busy &&
    !!snapshot &&
    validationMatches(snapshot, removalOnly)
  );
}
