import { classes } from "@/shared/components/ui/classNames";
import { LandingActions } from "./LandingActions";
import { LandingReveal } from "./LandingReveal";
import styles from "./landing.module.css";
import motion from "./landingMotion.module.css";

export function LandingFinalCall() {
  return (
    <LandingReveal
      as="section"
      className={classes(styles.closingCta, motion.closingSequence)}
      variant="sequence"
      labelledBy="landing-start-title"
    >
      <h2
        id="landing-start-title"
        className={classes(styles.closingCtaHeading, motion.stepItem)}
      >
        Add your first source
      </h2>
      <p
        className={classes(
          styles.closingCtaDesc,
          motion.stepItem,
          motion.stepItemNext,
        )}
      >
        Start with one or two public pages, review the suggested fields, and see
        your dataset take shape in minutes.
      </p>
      <LandingActions placement="closing" />
    </LandingReveal>
  );
}
