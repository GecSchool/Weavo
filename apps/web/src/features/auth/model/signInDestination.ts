import { workspaceHomeHref } from "@/shared/model/workspaceLinks";

export function signInDestination(next: string | string[] | undefined) {
  const fallback = workspaceHomeHref;

  if (
    typeof next !== "string" ||
    !next.startsWith("/") ||
    next.startsWith("//")
  ) {
    return fallback;
  }

  try {
    const origin = "https://weavo.invalid";
    const url = new URL(next, origin);
    const allowed =
      url.pathname === workspaceHomeHref ||
      url.pathname.startsWith("/projects/") ||
      url.pathname === "/account/settings";
    return url.origin === origin && allowed
      ? url.pathname + url.search
      : fallback;
  } catch {
    return fallback;
  }
}
