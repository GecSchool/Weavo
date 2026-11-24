export function signInDestination(next: string | string[] | undefined) {
  const fallback = "/projects";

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
      url.pathname === "/projects" ||
      url.pathname.startsWith("/projects/") ||
      url.pathname === "/account/settings";
    return url.origin === origin && allowed
      ? url.pathname + url.search
      : fallback;
  } catch {
    return fallback;
  }
}
