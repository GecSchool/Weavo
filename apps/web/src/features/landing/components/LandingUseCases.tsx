import { LandingReveal } from "./LandingReveal";
import styles from "./landing.module.css";
import motion from "./landingMotion.module.css";

export function LandingUseCases() {
  return (
    <section className={styles.usecasesSection} id="use-cases">
      <div className={styles.usecasesEditorial}>
        <div className={styles.usecasesIntro}>
          <LandingReveal variant="intro" className={motion.sectionIntro}>
            <h2 className={styles.sectionHeading}>Use cases</h2>
            <p className={styles.sectionDesc}>
              When the information you need lives across several public
              websites, Weavo keeps it in one place with one structure.
            </p>
          </LandingReveal>
        </div>

        <div className={styles.usecasesStories}>
          <LandingReveal as="article" className={styles.storyItem}>
            <h3 className={styles.storyTitle}>Track grant opportunities</h3>
            <p className={styles.storyBody}>
              Bring city and university grant listings into one dataset with
              consistent titles, organizations, and application deadlines.
              Instead of checking each portal every week, scan upcoming
              deadlines in one table.
            </p>
            <p className={styles.storyMeta}>
              Sources: municipal grant portals, university funding pages
            </p>
          </LandingReveal>

          <LandingReveal as="article" className={styles.storyItem}>
            <h3 className={styles.storyTitle}>Monitor public notices</h3>
            <p className={styles.storyBody}>
              Follow announcements, hearings, and regulatory updates published
              across several public agencies in one place. Filter the combined
              feed to find the items relevant to your work without missing a
              posting.
            </p>
            <p className={styles.storyMeta}>
              Sources: agency notice boards, public hearing calendars
            </p>
          </LandingReveal>

          <LandingReveal as="article" className={styles.storyItem}>
            <h3 className={styles.storyTitle}>Build with public data</h3>
            <p className={styles.storyBody}>
              Use the read-only API to feed collected records directly into an
              internal tool, directory, or lightweight app. Keep your
              application focused on its own logic while Weavo handles reading
              the source pages.
            </p>
            <p className={styles.storyMeta}>
              Output: read-only JSON endpoint backed by your approved fields
            </p>
          </LandingReveal>
        </div>
      </div>
    </section>
  );
}
