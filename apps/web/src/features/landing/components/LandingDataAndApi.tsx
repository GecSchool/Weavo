import { classes } from "@/shared/components/ui/classNames";
import { landingApiResponse } from "../model/landingRecords";
import { LandingRecordsPreview } from "./LandingRecordsPreview";
import { LandingReveal } from "./LandingReveal";
import styles from "./landing.module.css";
import motion from "./landingMotion.module.css";

export function LandingDataAndApi() {
  return (
    <section className={styles.section} id="results">
      <LandingReveal
        variant="intro"
        className={classes(styles.sectionHeader, motion.sectionIntro)}
      >
        <h2 className={styles.sectionHeading}>Data &amp; API</h2>
        <p className={styles.sectionDesc}>
          Inspect collected records directly in Weavo or read them from your own
          software through a read-only API.
        </p>
      </LandingReveal>

      <div className={styles.resultsGrid}>
        <LandingReveal variant="card" className={styles.resultCard}>
          <h3 className={styles.resultTitle}>Browse in Weavo</h3>
          <p className={styles.resultDesc}>
            Filter by source, sort by deadline, and inspect every collected
            record in one table.
          </p>

          <LandingRecordsPreview />
        </LandingReveal>

        <LandingReveal
          variant="card"
          className={classes(styles.resultCard, motion.enterLater)}
        >
          <h3 className={styles.resultTitle}>Use the read-only API</h3>
          <p className={styles.resultDesc}>
            Fetch the same structured records as JSON to power internal tools,
            dashboards, or apps.
          </p>

          <div className={styles.apiBox}>
            <div className={styles.apiRequest}>
              <span className={styles.apiMethod}>GET</span>
              {"/api/projects/{projectId}/v1/records"}
            </div>
            <pre className={styles.apiResponse}>
              <code>{landingApiResponse}</code>
            </pre>
          </div>
        </LandingReveal>
      </div>

      <div className={styles.healthScopeGrid}>
        <div className={styles.infoNoteCard}>
          <h3 className={styles.infoNoteTitle}>
            Scheduled collection &amp; rule repair
          </h3>
          <p className={styles.infoNoteBody}>
            Weavo collects from your approved sources on a schedule. If a
            website changes its layout and breaks a collection rule, Weavo
            attempts to repair it automatically and flags the source for your
            review if the repair cannot be verified.
          </p>
        </div>
        <div className={styles.infoNoteCard}>
          <h3 className={styles.infoNoteTitle}>Supported scope</h3>
          <p className={styles.infoNoteBody}>
            Weavo collects text from public web pages. Pages behind a login or
            CAPTCHA, images, and file attachments are outside its supported
            scope.
          </p>
        </div>
      </div>
    </section>
  );
}
