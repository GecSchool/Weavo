export function readSessionValue(key: string) {
  try {
    return key && typeof window !== "undefined"
      ? (window.sessionStorage.getItem(key) ?? "")
      : "";
  } catch {
    return "";
  }
}

export function storeSessionValue(key: string, value: string) {
  try {
    window.sessionStorage.setItem(key, value);
    return true;
  } catch {
    return false;
  }
}
