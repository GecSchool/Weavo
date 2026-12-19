import { classes } from "@/shared/components/ui/classNames";
import { LandingActions } from "./LandingActions";
import { LandingWorkspacePreview } from "./LandingWorkspacePreview";
import styles from "./landing.module.css";
import motion from "./landingMotion.module.css";

export function LandingHero() {
  return (
    <section className={classes(styles.hero, motion.heroIntro)}>
      <h1 className={styles.heroHeadline}>
        <span className={styles.headlineLineWrap}>
          <span className={classes(styles.headlineLine, motion.headlineLine)}>
            Turn text from public websites
          </span>
        </span>{" "}
        <span className={styles.headlineLineWrap}>
          <span className={classes(styles.headlineLine, motion.headlineLine)}>
            into one structured dataset
          </span>
        </span>
      </h1>
      <p className={classes(styles.heroLead, motion.heroLead)}>
        Add public web pages, review the suggested fields and sample records,
        and keep one clean dataset you can browse in Weavo or read through an
        API.
      </p>

      <LandingActions placement="hero" />

      <p className={classes(styles.heroScopeNote, motion.heroScopeNote)}>
        Works with public web pages containing text — no integrations required.
      </p>

      <LandingWorkspacePreview />
    </section>
  );
}
