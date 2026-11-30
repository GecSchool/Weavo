"use client";

import { useEffect, useEffectEvent, useRef, type RefObject } from "react";

export function useDialogExit(
  ref: RefObject<HTMLDialogElement | null>,
  open: boolean,
  onExitComplete?: () => void,
) {
  const wasOpen = useRef(open);
  const notifyExit = useEffectEvent(() => onExitComplete?.());
  const observesExit = onExitComplete !== undefined;

  useEffect(() => {
    const closing = wasOpen.current && !open;
    wasOpen.current = open;
    if (!closing || !observesExit) return;

    const dialog = ref.current;
    const animations = dialog?.getAnimations?.() ?? [];
    if (!animations.length) {
      notifyExit();
      return;
    }

    let active = true;
    void Promise.allSettled(
      animations.map((animation) => animation.finished),
    ).then(() => {
      if (active && !dialog?.open) notifyExit();
    });
    return () => {
      active = false;
    };
  }, [open, observesExit, ref]);
}
