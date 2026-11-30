export function recordsPath(projectId: string, version: number) {
  return `/api/projects/${encodeURIComponent(projectId)}/v${version}/records`;
}
