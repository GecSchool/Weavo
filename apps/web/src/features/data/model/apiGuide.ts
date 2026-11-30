import type { ActiveSchema } from "@/features/projects/types/activeSchema";
import { recordsPath } from "../services/recordsPath";

export function apiGuide({
  projectId,
  schema,
  base,
  lastConfirmed,
}: {
  projectId: string;
  schema: ActiveSchema;
  base?: string;
  lastConfirmed: boolean;
}) {
  const version = schema.schemaVersion;
  const endpointTitle = lastConfirmed
    ? "Last confirmed endpoint"
    : "Active endpoint";
  const path = recordsPath(projectId, version);
  const host =
    base && /^https?:\/\//.test(base)
      ? base.replace(/\/+$/, "")
      : "https://<api-host>";
  const endpoint = `${host}${path}`.replaceAll("'", "'\\''");
  const command = `curl -H 'X-API-Key: YOUR_API_KEY' \\\n  '${endpoint}'`;
  return { version, endpointTitle, path, command };
}
