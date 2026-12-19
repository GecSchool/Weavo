"use client";

import { useEffect, useRef } from "react";
import { classes } from "@/shared/components/ui/classNames";
import styles from "./landing.module.css";
import motion from "./landingMotion.module.css";

const wordmarkScrollLead = 48;

export function LandingWordmark() {
  const wrapper = useRef<HTMLDivElement>(null);

  useEffect(() => {
    const element = wrapper.current;
    if (!element || typeof window.matchMedia === "undefined") return;

    const preference = window.matchMedia("(prefers-reduced-motion: reduce)");
    let frame = 0;

    function updateWordmark() {
      frame = 0;
      if (!element || preference.matches) return;

      const remaining =
        document.documentElement.scrollHeight -
        window.innerHeight -
        window.scrollY;
      const scrollDistance = element.clientHeight + wordmarkScrollLead;
      const offsetRatio = Math.min(1, Math.max(0, remaining / scrollDistance));
      const liftOffset = offsetRatio ** 3;
      element.style.setProperty(
        "--landing-wordmark-offset",
        String(liftOffset),
      );
      element.style.setProperty(
        "--landing-wordmark-scroll-remaining",
        String(offsetRatio),
      );
    }

    function scheduleUpdate() {
      if (!frame && !preference.matches) {
        frame = window.requestAnimationFrame(updateWordmark);
      }
    }

    window.addEventListener("scroll", scheduleUpdate, { passive: true });
    window.addEventListener("resize", scheduleUpdate);
    preference.addEventListener("change", scheduleUpdate);
    updateWordmark();

    return () => {
      window.removeEventListener("scroll", scheduleUpdate);
      window.removeEventListener("resize", scheduleUpdate);
      preference.removeEventListener("change", scheduleUpdate);
      window.cancelAnimationFrame(frame);
    };
  }, []);

  return (
    <div ref={wrapper} className={styles.wordmarkWrap} aria-hidden="true">
      <span className={classes(styles.giantWordmark, motion.wordmark)}>
        weavo
      </span>
    </div>
  );
}
