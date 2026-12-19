import type { CSSProperties } from "react";
import { classes } from "@/shared/components/ui/classNames";
import { landingRecords } from "../model/landingRecords";
import styles from "./landing.module.css";
import motion from "./landingMotion.module.css";

export function LandingMobileRecords() {
  return (
    <ul className={styles.wsMobileRecords} aria-label="Collected records">
      {landingRecords.slice(0, 3).map((record, index) => (
        <li
          key={record.title}
          className={classes(styles.wsMobileRecord, motion.heroRow)}
          style={{ "--landing-row-index": index } as CSSProperties}
        >
          <p className={styles.wsMobileTitle}>{record.title}</p>
          <p className={styles.wsMobileOrganization}>{record.organization}</p>
          <dl className={styles.wsMobileDetails}>
            <div>
              <dt>Deadline</dt>
              <dd>{record.deadline}</dd>
            </div>
            <div>
              <dt>Source</dt>
              <dd>{record.host}</dd>
            </div>
          </dl>
        </li>
      ))}
    </ul>
  );
}
