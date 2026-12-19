"use client";

import Link from "next/link";
import { useSessionState } from "@/features/auth/model/AuthProvider";
import { workspaceHomeHref } from "@/shared/model/workspaceLinks";
import styles from "./landing.module.css";

export function LandingAccountLinks() {
  const state = useSessionState();

  if (state === "checking") return null;

  return (
    <ul className={styles.footerLinks}>
      {state === "signedIn" ? (
        <li>
          <Link href={workspaceHomeHref} className={styles.footerLink}>
            Open dashboard
          </Link>
        </li>
      ) : (
        <>
          <li>
            <Link href="/signup" className={styles.footerLink}>
              Get started
            </Link>
          </li>
          <li>
            <Link href="/login" className={styles.footerLink}>
              Sign in
            </Link>
          </li>
        </>
      )}
    </ul>
  );
}
