export function sameDraftValue(left: unknown, right: unknown) {
  return JSON.stringify(left) === JSON.stringify(right);
}

export function reapplyProperties<T extends object>(
  base: T,
  edited: T,
  latest: T,
): T {
  const next = { ...latest };
  for (const key of Object.keys(edited) as (keyof T)[]) {
    if (!sameDraftValue(base[key], edited[key])) next[key] = edited[key];
  }
  return next;
}
