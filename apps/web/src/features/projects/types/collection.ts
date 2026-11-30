import type { ProjectSource, RecheckReceipt } from "./projectApi";

export type CollectionIssue = { code: string; message?: string };

export type JobSource = Omit<
  ProjectSource,
  "listUrl" | "currentIssue" | "currentRecheck"
> & {
  issue: CollectionIssue | null;
};

export type ProjectJob = {
  id: string;
  type: string;
  status: string;
  createdAt: string;
  sources: JobSource[];
  changeResult?: AppliedChange | null;
};

export const changeKinds = [
  "INITIAL",
  "SOURCE_CHANGE",
  "SCHEMA_REVISION",
  "CONNECTOR_UPDATE",
  "SCHEMA_METADATA",
] as const;
export const changeStates = [
  "APPLYING",
  "HELD",
  "COMPLETED",
  "FAILED",
] as const;

export type AppliedChange = {
  kind: (typeof changeKinds)[number];
  state: (typeof changeStates)[number];
  activeSchemaVersion: number | null;
  deletionHeld: boolean;
};

export type CollectionService = {
  listJobs: (
    projectId: string,
    sourceId?: string,
    signal?: AbortSignal,
  ) => Promise<ProjectJob[]>;
  getJob: (
    projectId: string,
    jobId: string,
    signal?: AbortSignal,
  ) => Promise<ProjectJob>;
  collect: (projectId: string, sourceId?: string) => Promise<string>;
  recheck: (projectId: string, sourceId: string) => Promise<RecheckReceipt>;
};
