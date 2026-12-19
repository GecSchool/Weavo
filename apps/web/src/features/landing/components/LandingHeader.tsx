import Link from "next/link";
import { Logo } from "@/shared/components/ui/Logo";
import { landingLinks } from "../model/landingLinks";
import { LandingActions } from "./LandingActions";
import styles from "./landing.module.css";

export function LandingHeader() {
  return (
    <header className={styles.siteHeader}>
      <Link href="/" className={styles.brandLink} aria-label="Weavo home">
        <Logo className={styles.landingLogo} />
      </Link>

      <nav className={styles.headerNav} aria-label="Primary">
        {landingLinks.map(({ href, label }) => (
          <a className={styles.navLink} href={href} key={href}>
            {label}
          </a>
        ))}
      </nav>

      <LandingActions placement="header" />
    </header>
  );
}
