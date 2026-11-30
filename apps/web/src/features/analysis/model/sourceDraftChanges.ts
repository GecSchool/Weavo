import { completeHttpUrl } from "@/shared/model/completeHttpUrl";
import {
  checkPublicListUrl,
  INVALID_PUBLIC_LIST_URL,
  publicListUrl,
} from "@/shared/model/publicListUrl";
import type { ProjectSource } from "@/features/projects/types/projectApi";
export function validateSourceUrl(input: string, sources: ProjectSource[]) {
  const value = completeHttpUrl(input);
  const result = checkPublicListUrl(value, (url) =>
    sources.some(({ listUrl }) => publicListUrl(listUrl) === url),
  );
  if (result.kind === "invalid") return { error: INVALID_PUBLIC_LIST_URL };
  if (result.kind === "duplicate")
    return { error: "This URL is already in the project." };
  return { value };
}
