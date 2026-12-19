"use client";

import { useEffect, useRef, type ReactNode } from "react";
import { classes } from "@/shared/components/ui/classNames";
import motion from "./landingMotion.module.css";

const revealVariants = {
  content: { className: motion.reveal, visibleRatio: 0.4 },
  intro: { className: motion.reveal, visibleRatio: 0.65 },
  card: { className: motion.cardReveal, visibleRatio: 0.12 },
  sequence: { className: motion.revealSequence, visibleRatio: 0.4 },
  surface: { className: motion.closingReveal, visibleRatio: 0.12 },
};

export function LandingReveal({
  as: Tag = "div",
  children,
  className,
  labelledBy,
  label,
  variant = "content",
}: {
  as?: "article" | "div" | "section";
  children: ReactNode;
  className?: string;
  labelledBy?: string;
  label?: string;
  variant?: keyof typeof revealVariants;
}) {
  const target = useRef<HTMLElement | null>(null);

  useEffect(() => {
    const element = target.current;
    if (
      !element ||
      typeof IntersectionObserver === "undefined" ||
      window.matchMedia?.("(prefers-reduced-motion: reduce)").matches
    ) {
      return;
    }

    const { visibleRatio } = revealVariants[variant];
    const bounds = element.getBoundingClientRect();
    const threshold =
      visibleRatio * Math.min(1, window.innerHeight / bounds.height);
    const observer = new IntersectionObserver(
      ([entry]) => {
        if (!entry?.isIntersecting || entry.intersectionRatio < threshold)
          return;

        element.dataset.reveal = "visible";
        observer.disconnect();
      },
      { threshold },
    );

    const visibleHeight =
      Math.min(bounds.bottom, window.innerHeight) - Math.max(bounds.top, 0);
    if (visibleHeight < threshold * bounds.height) {
      element.dataset.reveal = "pending";
    }
    observer.observe(element);

    return () => {
      observer.disconnect();
      delete element.dataset.reveal;
    };
  }, [variant]);

  return (
    <Tag
      ref={(node: HTMLElement | null) => {
        target.current = node;
      }}
      className={classes(revealVariants[variant].className, className)}
      aria-labelledby={labelledBy}
      aria-label={label}
    >
      {children}
    </Tag>
  );
}
