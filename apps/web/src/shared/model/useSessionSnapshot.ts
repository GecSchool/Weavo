"use client";

import { useCallback, useSyncExternalStore } from "react";
import { readSessionValue, storeSessionValue } from "./sessionStorage";

const changes = new EventTarget();
const fallback = new Map<string, string>();
const emptySnapshot = () => "";

export function readSessionSnapshot(key: string) {
  return fallback.get(key) ?? readSessionValue(key);
}

export function writeSessionSnapshot(key: string, value: string) {
  if (!key || readSessionSnapshot(key) === value) return;
  if (storeSessionValue(key, value)) fallback.delete(key);
  else fallback.set(key, value);
  changes.dispatchEvent(new Event(key));
}

export function useSessionSnapshot(key: string) {
  const subscribe = useCallback(
    (onChange: () => void) => {
      if (!key) return () => {};
      changes.addEventListener(key, onChange);
      return () => changes.removeEventListener(key, onChange);
    },
    [key],
  );
  const snapshot = useCallback(() => readSessionSnapshot(key), [key]);
  return useSyncExternalStore(subscribe, snapshot, emptySnapshot);
}
