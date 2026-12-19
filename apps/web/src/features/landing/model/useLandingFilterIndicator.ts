"use client";

import { useLayoutEffect, useRef } from "react";

export function useLandingFilterIndicator(selection: string) {
  const group = useRef<HTMLDivElement>(null);

  useLayoutEffect(() => {
    const element = group.current;
    if (!element) return;

    function placeIndicator() {
      const activeButton = element?.querySelector<HTMLButtonElement>(
        'button[aria-pressed="true"]',
      );
      if (!element || !activeButton) return;

      const button = activeButton.getBoundingClientRect();
      const origin = element.getBoundingClientRect();
      element.style.setProperty(
        "--landing-filter-x",
        `${button.left - origin.left}px`,
      );
      element.style.setProperty("--landing-filter-width", `${button.width}px`);
      element.dataset.indicator = "ready";
    }

    placeIndicator();
    if (typeof ResizeObserver === "undefined") return;

    const observer = new ResizeObserver(placeIndicator);
    observer.observe(element);
    element
      .querySelectorAll("button")
      .forEach((button) => observer.observe(button));
    return () => observer.disconnect();
  }, [selection]);

  return group;
}
