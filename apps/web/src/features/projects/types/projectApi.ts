export type ProjectSummary = {
  id: string;
  name: string;
  status: string;
};

export type AvailableProject = ProjectSummary & {
  kind: "available";
  purpose: string;
  emailEnabled: boolean;
  currentAnalysisId: string | null;
  currentJobId: string | null;
  lastSuccessAt: string | null;
};

export type BlockedProject = Omit<ProjectSummary, "status"> & {
  kind: "blocked";
  status: "DELETING" | "DELETE_FAILED";
};

export type ProjectListItem = AvailableProject | BlockedProject;

export type ProjectSource = {
  id: string;
  listUrl: string;
  status: string;
  lastSuccessAt: string | null;
  nextScheduledAt: string | null;
  durationMs: number | null;
  listItemCount: number | null;
  normalExtractedRecordCount: number | null;
};

export type ProjectDetails = AvailableProject & { sources: ProjectSource[] };

export type NewProject = {
  name: string;
  purpose: string;
  sourceUrls: string[];
  emailEnabled: boolean;
};

export type AnalysisMode = "initial" | "schema_revision" | "source_attachment";

export type ProjectSettingsChange = { name?: string; emailEnabled?: boolean };

export type ProjectService = {
  list: (signal?: AbortSignal) => Promise<ProjectListItem[]>;
  get: (id: string, signal?: AbortSignal) => Promise<ProjectDetails>;
  create: (
    input: NewProject,
    requestKey: string,
  ) => Promise<{ projectId: string }>;
  update: (
    id: string,
    changes: ProjectSettingsChange,
  ) => Promise<ProjectDetails>;
  remove: (id: string) => Promise<{ jobId: string }>;
  listSources: (id: string, signal?: AbortSignal) => Promise<ProjectSource[]>;
  beginAnalysis: (
    id: string,
    sourceIds: string[],
    mode: AnalysisMode,
  ) => Promise<{ analysisId: string; jobId: string }>;
};
