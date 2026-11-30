const sessionKey = "weavo:session-version";

export function withSessionLock(operation: () => Promise<void>) {
  if (typeof navigator !== "undefined" && navigator.locks) {
    return navigator.locks.request(sessionKey, operation);
  }
  return operation();
}

export function readSessionVersion() {
  try {
    return window.localStorage.getItem(sessionKey);
  } catch {
    return undefined;
  }
}

export function markSessionChange() {
  try {
    // Share only a marker for explicit account changes. Refreshes keep it intact.
    const version = window.crypto.randomUUID();
    window.localStorage.setItem(sessionKey, version);
    return version;
  } catch {
    return undefined;
  }
}
