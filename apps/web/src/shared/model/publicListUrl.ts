export function publicListUrl(input: string) {
  try {
    const url = new URL(input);
    return (url.protocol === "http:" || url.protocol === "https:") &&
      !url.username &&
      !url.password
      ? url.href
      : undefined;
  } catch {
    return undefined;
  }
}

export const INVALID_PUBLIC_LIST_URL = "Enter a public HTTP or HTTPS URL.";

export function checkPublicListUrl(
  input: string,
  isListed: (url: string) => boolean,
) {
  const canonical = publicListUrl(input);
  if (canonical === undefined) return { kind: "invalid" } as const;
  if (isListed(canonical)) return { kind: "duplicate" } as const;
  return { kind: "valid", canonical } as const;
}
