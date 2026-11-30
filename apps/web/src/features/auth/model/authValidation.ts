export function readEmailAddress(value: string) {
  const address = value.trim();
  return /^[^\s@]+@[^\s@]+$/.test(address) ? address : undefined;
}
