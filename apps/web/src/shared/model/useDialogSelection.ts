"use client";

import { useState } from "react";

export function useDialogSelection<T>() {
  const [selection, setSelection] = useState<{ value: T; open: boolean }>();
  return {
    value: selection?.value,
    open: selection?.open ?? false,
    show(value: T) {
      setSelection({ value, open: true });
    },
    close() {
      setSelection((current) => current && { ...current, open: false });
    },
    reset() {
      setSelection(undefined);
    },
    onExitComplete() {
      setSelection((current) => (current?.open ? current : undefined));
    },
  };
}
