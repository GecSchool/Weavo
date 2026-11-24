import { publicListUrl } from "@/features/projects/model/projectSourceUrl";
import type { ProjectSource } from "@/features/projects/types/projectApi";
export function validateSourceUrl(input: string, sources: ProjectSource[]) {
  const value = input.trim();
  const url = publicListUrl(value);
  if (!url) return { error: "Enter a public HTTP or HTTPS URL." };
  if (sources.some(({ listUrl }) => publicListUrl(listUrl) === url))
    return { error: "This URL is already in the project." };
  return { value };
}
