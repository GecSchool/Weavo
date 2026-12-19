"use client";

import Link from "next/link";
import { useSessionState } from "@/features/auth/model/AuthProvider";
import { buttonClasses } from "@/shared/components/ui/Button";
import { classes } from "@/shared/components/ui/classNames";
import { workspaceHomeHref } from "@/shared/model/workspaceLinks";
import styles from "./landing.module.css";
import motion from "./landingMotion.module.css";

const actionStyles = {
  header: {
    group: styles.headerActions,
    primary: classes(styles.btnHeader, styles.btnHeaderStart),
    secondary: classes(styles.btnHeader, styles.btnHeaderSignin),
  },
  hero: {
    group: classes(styles.heroActions, motion.heroActions),
    primary: classes(styles.btnHero, styles.btnHeroPrimary),
    secondary: classes(styles.btnHero, styles.btnHeroSecondary),
  },
  closing: {
    group: classes(
      styles.closingCtaActions,
      motion.stepItem,
      motion.stepItemLater,
    ),
    primary: styles.btnDarkPrimary,
    secondary: styles.btnDarkSecondary,
  },
};

export function LandingActions({
  placement,
}: {
  placement: keyof typeof actionStyles;
}) {
  const state = useSessionState();
  const { group, primary, secondary } = actionStyles[placement];

  const isSignedIn = state === "signedIn";
  const getStarted = state !== "checking" && (
    <Link
      href={isSignedIn ? workspaceHomeHref : "/signup"}
      className={buttonClasses({
        variant: "ghost",
        className: classes(primary, styles.actionLink),
      })}
    >
      {isSignedIn ? "Open dashboard" : "Get started"}
    </Link>
  );
  const signIn = state !== "checking" && !isSignedIn && (
    <Link
      href="/login"
      className={buttonClasses({
        variant: "ghost",
        className: classes(secondary, styles.actionLink),
      })}
    >
      Sign in
    </Link>
  );

  return (
    <div
      className={classes(group, styles.actionArea)}
      aria-busy={state === "checking"}
    >
      <div className={styles.actionSizing} aria-hidden="true">
        {placement === "header" && (
          <span
            className={buttonClasses({
              variant: "ghost",
              className: classes(secondary, styles.actionLink),
            })}
          >
            Sign in
          </span>
        )}
        <span
          className={buttonClasses({
            variant: "ghost",
            className: classes(primary, styles.actionLink),
          })}
        >
          Get started
        </span>
        {placement !== "header" && (
          <span
            className={buttonClasses({
              variant: "ghost",
              className: classes(secondary, styles.actionLink),
            })}
          >
            Sign in
          </span>
        )}
      </div>
      <div className={styles.actionContent}>
        {placement === "header" && signIn}
        {getStarted}
        {placement !== "header" && signIn}
      </div>
      {state === "checking" && (
        <span className="sr-only" role="status">
          Checking your session…
        </span>
      )}
    </div>
  );
}
