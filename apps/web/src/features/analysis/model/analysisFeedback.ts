import { ApiError } from "@/shared/types/ApiError";
import type { AnalysisError, CandidateIssue } from "../types/analysis";

export const previousChangePending =
  "Approval is on hold while the previous change finishes. The draft stays available.";

export function candidateIssues(error: unknown): CandidateIssue[] {
  if (!(error instanceof ApiError) || error.code !== "INVALID_CANDIDATE")
    return [];
  const entries: unknown = error.details?.errors;
  if (!Array.isArray(entries)) return [];
  return entries.flatMap((entry: unknown): CandidateIssue[] => {
    if (
      !entry ||
      typeof entry !== "object" ||
      !("path" in entry) ||
      typeof entry.path !== "string"
    )
      return [];
    const field = entry.path.split(".").at(-1);
    const message = field?.endsWith("selector")
      ? "Check this CSS selector."
      : field === "api_name"
        ? "Check the API field name."
        : field === "url_template"
          ? "Check the list URL template."
          : field === "attribute" || field === "url_attribute"
            ? "Check the attribute name."
            : "Check this setting before saving.";
    return [{ path: entry.path, message }];
  });
}

const analysisIssueLabels: Record<string, string> = {
  ACCESS_BLOCKED: "The source blocked access.",
  EXTRACTION_FAILED: "The field could not be extracted.",
  EMPTY_LIST: "The collection found no list items.",
  EMPTY_EXTRACTION: "No records could be extracted for this project.",
  SOURCE_UNAVAILABLE: "The source could not be reached.",
  NAVIGATION_FAILED: "The page could not be opened using this rule.",
  PARSER_FAILED: "The field value could not be parsed.",
  TECHNICAL_FAILURE: "A service error interrupted validation.",
};

export function analysisIssueText(error: AnalysisError | null | undefined) {
  return error
    ? (analysisIssueLabels[error.code] ?? "Validation could not be completed.")
    : undefined;
}
