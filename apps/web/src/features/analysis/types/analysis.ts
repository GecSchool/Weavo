import type { FieldType } from "@/features/projects/types/activeSchema";
import type { AnalysisMode } from "@/features/projects/types/projectApi";
export { fieldTypes as analysisFieldTypes } from "@/features/projects/types/activeSchema";
export type AnalysisFieldType = FieldType;

export type AnalysisField = {
  field_id: string;
  api_name: string;
  display_name: string;
  description: string | null;
  display_order: number;
  type: AnalysisFieldType;
  nullable: boolean;
  recommendation_reason?: string | null;
};

export type ExtractRule =
  { type: "TEXT"; attribute: null } | { type: "ATTRIBUTE"; attribute: string };

export type DetailNavigation = {
  access: { method: "BROWSER"; wait_selector: string };
  open: {
    type: "LINK" | "CLICK";
    selector: string;
    target: "CURRENT_TAB" | "NEW_TAB" | "MODAL";
    url_attribute?: string;
  };
  return: {
    type: "HISTORY_BACK" | "CLOSE_TAB" | "CLOSE";
    wait_selector: string;
    selector?: string;
  };
};

export type FieldConnector = {
  field_id: string;
  location: "LIST" | "DETAIL" | "ABSENT";
  selector?: string | null;
  extract?: ExtractRule | null;
  parser?: { code: string } | null;
  detail_navigation?: DetailNavigation | null;
};

export type Pagination = {
  type:
    | "NONE"
    | "NEXT_LINK"
    | "URL_TEMPLATE"
    | "CLICK_NEXT"
    | "LOAD_MORE"
    | "SCROLL";
  selector?: string;
  url_attribute?: string;
  wait_selector?: string;
  url_template?: string;
  start?: number;
  step?: number;
  scroll_container_selector?: string;
};

export type ListNavigation = {
  list_url: string;
  initial_actions: { type: "CLICK"; selector: string; wait_selector: string }[];
  list_access: { method: "HTTP" | "BROWSER"; wait_selector?: string | null };
  item_selector: string;
  pagination: Pagination;
};

export type SourceRule = {
  project_source_id: string;
  connector_revision: number;
  navigation: ListNavigation;
  field_connectors: FieldConnector[];
};

export type Candidate = {
  fields: AnalysisField[];
  source_rules: SourceRule[];
  excluded_project_source_ids: string[];
};

export type AnalysisError = { code: string; message?: string; stage?: string };
export type SampleField = {
  field_id: string;
  raw_values: string[];
  match_count: number | null;
  value: string | number | boolean | null;
  status: "SUCCESS" | "ABSENT" | "FAILED";
  error: AnalysisError | null;
  failure_expires_at: string | null;
};

export type AnalysisSample = {
  sample_index: number;
  source_url: string | null;
  fields: SampleField[];
};
export type AnalysisSource = {
  project_source_id: string;
  status: string;
  validation_revision: number | null;
  sample_revision: number | null;
  samples: AnalysisSample[];
  error: AnalysisError | null;
};

export type SourceRemovalImpact =
  | { project_source_id: string; status: "READY"; record_count: number }
  | { project_source_id: string; status: "UNAVAILABLE"; record_count: null };

export type SourceRemovalPreview = {
  revision: number;
  removal_only: boolean;
  sources: SourceRemovalImpact[];
};

export type RuleChange = {
  project_source_id: string;
  field_id: string | null;
  kind: "ADDED" | "UPDATED" | "REMOVED";
};

export type RuleChangeSummary = { revision: number; entries: RuleChange[] };

export type AnalysisSnapshot = {
  analysis_id: string;
  mode?: AnalysisMode;
  status: "RUNNING" | "READY" | "FAILED" | "CANCELLED";
  candidate_revision: number;
  recommendation_sample_count: number | null;
  rule_changes?: RuleChangeSummary;
  approval_block?: { code: "PREVIOUS_CHANGE_PENDING" } | null;
  validation_status: string | null;
  candidate: Candidate | null;
  sources: AnalysisSource[];
  source_removal_preview?: SourceRemovalPreview | null;
};

export type CandidateChanges = {
  fields?: (Partial<Omit<AnalysisField, "recommendation_reason">> & {
    field_id: string;
  })[];
  source_rules?: (Pick<SourceRule, "project_source_id"> &
    Partial<Pick<SourceRule, "navigation" | "field_connectors">>)[];
  delete_field_ids?: string[];
  excluded_project_source_ids?: string[];
};

export type CandidateIssue = { path: string; message: string };

export type SourceChange =
  { kind: "add"; url: string } | { kind: "remove"; sourceId: string };

export type SourceChangeReceipt =
  | { kind: "add"; revision: number; sourceId: string; jobId: string }
  | { kind: "remove"; revision: number; sourceId: string };

export type AnalysisDraftService = {
  changeSource: (
    revision: number,
    change: SourceChange,
  ) => Promise<SourceChangeReceipt>;
  get: (signal?: AbortSignal) => Promise<AnalysisSnapshot>;
  save: (
    revision: number,
    changes: CandidateChanges,
  ) => Promise<{ revision: number; validation: "PASSED" | "PENDING" }>;
  changeSource: (
    revision: number,
    change: SourceChange,
  ) => Promise<SourceChangeReceipt>;

  approve: (revision: number) => Promise<string>;
  retry: (sourceId: string) => Promise<string>;
  cancel: (revision: number) => Promise<void>;
  jobStatus: (jobId: string, signal?: AbortSignal) => Promise<string>;
};

export type AnalysisServices = {
  draft: (projectId: string, analysisId: string) => AnalysisDraftService;
  publishedSamples: (
    projectId: string,
    version: number,
    signal?: AbortSignal,
  ) => Promise<Record<string, unknown>[]>;
};
