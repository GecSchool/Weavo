import { completeHttpUrl } from "@/shared/model/completeHttpUrl";
import {
  checkPublicListUrl,
  INVALID_PUBLIC_LIST_URL,
} from "@/shared/model/publicListUrl";
import type { NewProject } from "../types/projectApi";

export function normalizeProjectInput(input: NewProject): NewProject {
  return {
    ...input,
    name: input.name.trim(),
    purpose: input.purpose.trim(),
    sourceUrls: input.sourceUrls.map(completeHttpUrl),
  };
}

export type ProjectCreationErrors = {
  name?: string;
  purpose?: string;
  sourceUrls: (string | undefined)[];
};

export function validateProjectCreation(
  input: NewProject,
): ProjectCreationErrors {
  const seen = new Set<string>();
  return {
    name: input.name ? undefined : "Enter a project name.",
    purpose: input.purpose ? undefined : "Describe what you want to collect.",
    sourceUrls: input.sourceUrls.map((source) => {
      const result = checkPublicListUrl(source, (url) => seen.has(url));
      if (result.kind === "invalid") return INVALID_PUBLIC_LIST_URL;
      if (result.kind === "duplicate") return "This URL is already listed.";
      seen.add(result.canonical);
    }),
  };
}
