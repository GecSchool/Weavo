"use client";

import { useEffect, useRef, type ReactNode } from "react";
import motion from "./landingMotion.module.css";

export function LandingWorkflowScrollGate({
  children,
}: {
  children: ReactNode;
}) {
  const target = useRef<HTMLDivElement>(null);

  useEffect(() => {
    const element = target.current;
    if (!element || typeof window.matchMedia === "undefined") return;

    const desktopMotion = window.matchMedia(
      "(min-width: 1025px) and (prefers-reduced-motion: no-preference)",
    );
    let observer: IntersectionObserver | undefined;
    let hasRevealed = false;

    function reveal() {
      hasRevealed = true;
      element!.dataset.reveal = "visible";
      observer?.disconnect();
      window.removeEventListener("scroll", startObserving);
    }

    function startObserving() {
      if (hasRevealed || !desktopMotion.matches) return;
      window.removeEventListener("scroll", startObserving);

      if (typeof IntersectionObserver === "undefined") {
        reveal();
        return;
      }

      observer = new IntersectionObserver(([entry]) => {
        if (entry?.isIntersecting) reveal();
      });
      observer.observe(element!);
    }

    function syncPreference() {
      observer?.disconnect();
      window.removeEventListener("scroll", startObserving);

      if (!desktopMotion.matches || hasRevealed) {
        delete element!.dataset.reveal;
        return;
      }

      element!.dataset.reveal = "pending";
      if (window.scrollY > 0) {
        startObserving();
      } else {
        window.addEventListener("scroll", startObserving, { passive: true });
      }
    }

    syncPreference();
    desktopMotion.addEventListener("change", syncPreference);

    return () => {
      observer?.disconnect();
      window.removeEventListener("scroll", startObserving);
      desktopMotion.removeEventListener("change", syncPreference);
      delete element.dataset.reveal;
    };
  }, []);

  return (
    <div ref={target} className={motion.workflowOnScroll}>
      {children}
    </div>
  );
}
