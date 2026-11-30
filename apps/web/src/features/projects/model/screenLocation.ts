export function captureScreenLocation() {
  const url = window.location.href;
  return () => window.location.href === url;
}
