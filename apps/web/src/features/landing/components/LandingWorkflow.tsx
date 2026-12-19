import { classes } from "@/shared/components/ui/classNames";
import { LandingReveal } from "./LandingReveal";
import styles from "./landing.module.css";
import motion from "./landingMotion.module.css";

const collectionSources = [
  { url: "citygrants.gov/opportunities", recordCount: 18 },
  { url: "funding.northstate.edu/grants", recordCount: 12 },
] as const;

export function LandingWorkflow() {
  return (
    <section className={styles.section} id="workflow">
      <LandingReveal
        variant="intro"
        className={classes(styles.sectionHeader, motion.sectionIntro)}
      >
        <h2 className={styles.sectionHeading}>How it works</h2>
        <p className={styles.sectionDesc}>
          Set up a dataset in three steps. You review the fields and rules
          before anything is collected.
        </p>
      </LandingReveal>

      <div className={styles.workflowList}>
        <LandingReveal
          as="article"
          variant="card"
          className={classes(styles.workflowStage, motion.workflowCard)}
        >
          <div>
            <span className={styles.stageNum}>
              <span className={styles.stageNumeral}>1</span>
            </span>
            <h3 className={styles.stageTitle}>Add sources</h3>
            <p className={styles.stageDesc}>
              Start a project and paste the public listing URLs you want to
              combine. Weavo reads the text on each page and maps them into one
              shared project.
            </p>
          </div>
          <LandingReveal
            className={styles.stagePreview}
            label="Add sources preview"
            variant="sequence"
          >
            <div className={styles.previewHeader}>
              <span>Public Grants Monitor</span>
              <span className={styles.previewHeaderMeta}>2 URLs added</span>
            </div>
            <div className={styles.urlStack}>
              <div
                className={classes(
                  styles.urlRow,
                  motion.stepItem,
                  motion.sourceEntry,
                )}
              >
                <span className={styles.urlText}>
                  https://citygrants.gov/opportunities
                </span>
                <span className={styles.urlBadge}>City listing</span>
              </div>
              <div
                className={classes(
                  styles.urlRow,
                  motion.stepItem,
                  motion.sourceEntry,
                  motion.stepItemNext,
                )}
              >
                <span className={styles.urlText}>
                  https://funding.northstate.edu/grants
                </span>
                <span className={styles.urlBadge}>University listing</span>
              </div>
            </div>
          </LandingReveal>
        </LandingReveal>

        <LandingReveal
          as="article"
          variant="card"
          className={classes(
            styles.workflowStage,
            motion.workflowCard,
            motion.workflowCardNext,
          )}
        >
          <div>
            <span className={styles.stageNum}>
              <span className={styles.stageNumeral}>2</span>
            </span>
            <h3 className={styles.stageTitle}>Review the analysis</h3>
            <p className={styles.stageDesc}>
              Weavo suggests common fields across your sources and shows sample
              records. Rename fields, remove what you don’t need, or adjust
              collection rules before approving.
            </p>
          </div>
          <LandingReveal
            className={styles.stagePreview}
            label="Review suggested fields and sample record"
            variant="sequence"
          >
            <div className={styles.previewHeader}>
              <span>Suggested fields</span>
              <span className={styles.previewHeaderMeta}>
                Editable before approval
              </span>
            </div>
            <div className={classes(styles.fieldsRow, motion.stepItem)}>
              <span className={styles.fieldPill}>
                Title <span className={styles.fieldType}>text</span>
              </span>
              <span className={styles.fieldPill}>
                Organization <span className={styles.fieldType}>text</span>
              </span>
              <span className={styles.fieldPill}>
                Deadline <span className={styles.fieldType}>date</span>
              </span>
            </div>
            <div
              className={classes(
                styles.sampleRecord,
                motion.stepItem,
                motion.sampleAfterFields,
              )}
            >
              <span className={styles.sampleKey}>Title</span>
              <span className={styles.sampleVal}>
                Neighborhood Climate Resilience Grant
              </span>
              <span className={styles.sampleKey}>Organization</span>
              <span className={styles.sampleVal}>
                City Office of Sustainability
              </span>
              <span className={styles.sampleKey}>Deadline</span>
              <span className={styles.sampleVal}>May 15, 2026</span>
            </div>
            <p className={styles.previewFootNote}>
              Sample record extracted from citygrants.gov/opportunities
            </p>
          </LandingReveal>
        </LandingReveal>

        <LandingReveal
          as="article"
          variant="card"
          className={classes(
            styles.workflowStage,
            motion.workflowCard,
            motion.workflowCardLast,
          )}
        >
          <div>
            <span className={styles.stageNum}>
              <span className={styles.stageNumeral}>3</span>
            </span>
            <h3 className={styles.stageTitle}>Approve and collect</h3>
            <p className={styles.stageDesc}>
              Approving the setup starts the first collection right away. You
              can check collection status for each source independently as new
              records arrive.
            </p>
          </div>
          <LandingReveal
            className={styles.stagePreview}
            label="Collection status per source"
            variant="sequence"
          >
            <div className={styles.previewHeader}>
              <span>First collection</span>
              <span className={styles.previewHeaderMeta}>
                Approved · Running on schedule
              </span>
            </div>
            <div className={styles.sourceStatusList}>
              {collectionSources.map(({ url, recordCount }, index) => (
                <div
                  key={url}
                  className={classes(
                    styles.sourceStatusRow,
                    motion.stepItem,
                    motion.collectionRow,
                    index > 0 && motion.stepItemLater,
                  )}
                >
                  <span className={styles.sourceStatusUrl}>{url}</span>
                  <span className={styles.sourceStatusRight}>
                    <span
                      className={classes(
                        motion.stepItem,
                        motion.collectionCount,
                      )}
                    >
                      {recordCount} records
                    </span>
                    <span
                      className={classes(
                        styles.statusChipOk,
                        motion.stepItem,
                        motion.collectionBadge,
                      )}
                    >
                      <span
                        className={classes(styles.statusDot, styles.dotOk)}
                      />
                      Collected
                    </span>
                  </span>
                </div>
              ))}
            </div>
          </LandingReveal>
        </LandingReveal>
      </div>
    </section>
  );
}
