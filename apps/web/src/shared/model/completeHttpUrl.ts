const addressParts = /^([^/?#:\s@\\]+)(?::\d+)?(?:[/?#].*)?$/;
const dottedHostname =
  /^(?:[a-z\d](?:[a-z\d-]*[a-z\d])?\.)+[a-z\d](?:[a-z\d-]*[a-z\d])?\.?$/i;

export function completeHttpUrl(input: string): string {
  const value = input.trim();
  if (!addressParts.test(value) || /\s/.test(value)) return value;

  const completed = `https://${value}`;
  try {
    const { hostname } = new URL(completed);
    return dottedHostname.test(hostname) ? completed : value;
  } catch {
    return value;
  }
}
