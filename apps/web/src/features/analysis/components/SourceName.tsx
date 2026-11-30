function urlLink(value: string | null) {
  if (!value) return null;
  try {
    const url = new URL(value);
    return ["https:", "http:"].includes(url.protocol) ? url.href : null;
  } catch {
    return null;
  }
}
export function SourceName({ label }: { label: string }) {
  const href = urlLink(label);
  return href ? (
    <a
      className="break-all text-foreground underline"
      href={href}
      target="_blank"
      rel="noreferrer"
    >
      {label}
    </a>
  ) : (
    <span className="break-all">{label}</span>
  );
}
