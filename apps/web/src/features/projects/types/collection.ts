import type { ProjectSource } from "./projectApi";

export type CollectionIssue = { code: string; message?: string };

export type JobSource = Omit<ProjectSource, "listUrl"> & {
  issue: CollectionIssue | null;
};

export type ProjectJob = {
  id: string;
  type: string;
  status: string;
  createdAt: string;
  sources: JobSource[];
};

export type RecheckReceipt = { jobId: string; analysisId: string };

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
  activeVersion: (
    projectId: string,
    signal?: AbortSignal,
  ) => Promise<number | null>;
};
