"use client";

import { useEffect } from "react";

const leaveMessage = "Leave without saving your changes?";

type HistoryNavigationEvent = Event & {
  navigationType?: string;
  destination?: { sameDocument: boolean };
};

export function useUnsavedChanges(dirty: boolean) {
  useEffect(() => {
    if (!dirty) return;
    const navigation = (window as Window & { navigation?: EventTarget })
      .navigation;
    function warn(event: BeforeUnloadEvent) {
      event.preventDefault();
      event.returnValue = "";
    }
    function confirmHistory(event: HistoryNavigationEvent) {
      if (
        event.navigationType === "traverse" &&
        event.destination?.sameDocument &&
        event.cancelable &&
        !event.defaultPrevented &&
        !window.confirm(leaveMessage)
      ) {
        event.preventDefault();
      }
    }
    window.addEventListener("beforeunload", warn);
    navigation?.addEventListener("navigate", confirmHistory);
    return () => {
      window.removeEventListener("beforeunload", warn);
      navigation?.removeEventListener("navigate", confirmHistory);
    };
  }, [dirty]);

  function confirmNavigation() {
    return !dirty || window.confirm(leaveMessage);
  }

  function onNavigate(event: { preventDefault: () => void }) {
    if (!confirmNavigation()) event.preventDefault();
  }

  return { confirmNavigation, onNavigate };
}
