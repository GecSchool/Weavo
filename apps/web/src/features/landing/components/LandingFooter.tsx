import Link from "next/link";
import { Logo } from "@/shared/components/ui/Logo";
import { landingLinks } from "../model/landingLinks";
import { LandingAccountLinks } from "./LandingAccountLinks";
import { LandingWordmark } from "./LandingWordmark";
import styles from "./landing.module.css";

export function LandingFooter() {
  return (
    <footer role="contentinfo">
      <div className={styles.siteFooter}>
        <div className={styles.footerBrand}>
          <Link
            href="/"
            className={styles.footerBrandLink}
            aria-label="Weavo home"
          >
            <Logo className={styles.landingLogo} />
          </Link>
          <p className={styles.footerTagline}>
            Turn text from multiple public websites into one structured dataset.
          </p>
        </div>

        <div className={styles.footerNavGroups}>
          <div>
            <div className={styles.footerColTitle}>Product</div>
            <ul className={styles.footerLinks}>
              {landingLinks.map(({ href, label }) => (
                <li key={href}>
                  <a href={href} className={styles.footerLink}>
                    {label}
                  </a>
                </li>
              ))}
            </ul>
          </div>
          <div>
            <div className={styles.footerColTitle}>Account</div>
            <LandingAccountLinks />
          </div>
        </div>
      </div>
      <div className={styles.legalRow}>
        <span>&copy; 2026 Weavo. All rights reserved.</span>
      </div>

      <LandingWordmark />
    </footer>
  );
}
