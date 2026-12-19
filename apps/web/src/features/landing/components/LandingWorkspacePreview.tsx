import type { CSSProperties } from "react";
import { classes } from "@/shared/components/ui/classNames";
import {
  Table,
  TableBody,
  TableCell,
  TableHead,
  TableHeader,
  TableRow,
} from "@/shared/components/ui/Table";
import { landingRecords } from "../model/landingRecords";
import { LandingMobileRecords } from "./LandingMobileRecords";
import styles from "./landing.module.css";
import motion from "./landingMotion.module.css";

export function LandingWorkspacePreview() {
  return (
    <div className={classes(styles.workspaceWrap, motion.heroPreview)}>
      <div
        className={styles.workspace}
        role="region"
        aria-label="Public Grants Monitor dataset preview"
      >
        <div className={styles.wsTopbar}>
          <div className={styles.wsTopbarLeft}>
            <span className={styles.wsTitle}>Public Grants Monitor</span>
          </div>
          <div className={styles.wsTopbarRight}>
            <span>2 sources</span>
            <span>Last collected 14m ago</span>
          </div>
        </div>

        <div className={styles.wsBody}>
          <div className={styles.wsRail} aria-hidden="true">
            <div className={styles.railItem}>
              <svg
                width="16"
                height="16"
                viewBox="0 0 24 24"
                fill="none"
                stroke="currentColor"
                strokeWidth="1.75"
                strokeLinecap="round"
                strokeLinejoin="round"
                aria-hidden="true"
              >
                <path d="M10 13a5 5 0 0 0 7.54.54l3-3a5 5 0 0 0-7.07-7.07l-1.72 1.71" />
                <path d="M14 11a5 5 0 0 0-7.54-.54l-3 3a5 5 0 0 0 7.07 7.07l1.71-1.71" />
              </svg>
              <span>Sources</span>
            </div>
            <div className={styles.railItem}>
              <svg
                width="16"
                height="16"
                viewBox="0 0 24 24"
                fill="none"
                stroke="currentColor"
                strokeWidth="1.75"
                strokeLinecap="round"
                strokeLinejoin="round"
                aria-hidden="true"
              >
                <rect x="4" y="4" width="16" height="16" rx="2" />
                <line x1="8" y1="9" x2="16" y2="9" />
                <line x1="8" y1="15" x2="13" y2="15" />
              </svg>
              <span>Rules</span>
            </div>
            <div className={classes(styles.railItem, styles.isActive)}>
              <svg
                width="16"
                height="16"
                viewBox="0 0 24 24"
                fill="none"
                stroke="currentColor"
                strokeWidth="1.75"
                strokeLinecap="round"
                strokeLinejoin="round"
                aria-hidden="true"
              >
                <line x1="4" y1="6" x2="20" y2="6" />
                <line x1="4" y1="12" x2="20" y2="12" />
                <line x1="4" y1="18" x2="20" y2="18" />
              </svg>
              <span>Data</span>
            </div>
            <div className={styles.railItem}>
              <svg
                width="16"
                height="16"
                viewBox="0 0 24 24"
                fill="none"
                stroke="currentColor"
                strokeWidth="1.75"
                strokeLinecap="round"
                strokeLinejoin="round"
                aria-hidden="true"
              >
                <polyline points="16 18 22 12 16 6" />
                <polyline points="8 6 2 12 8 18" />
              </svg>
              <span>API</span>
            </div>
          </div>

          <div className={styles.wsPanel}>
            <div className={styles.wsPanelHead}>
              <div>
                <h2 className={styles.wsPanelTitle}>Collected records</h2>
                <p className={styles.wsPanelDesc}>
                  Combined from city grants and university funding pages into
                  shared fields.
                </p>
              </div>
            </div>

            <div
              className={styles.wsHealthBar}
              aria-label="Source collection status"
            >
              <span className={styles.wsHealthLabel}>Collection status</span>
              <div className={styles.wsSourceStatuses}>
                <span className={styles.sourceStatusPill}>
                  <span
                    className={classes(styles.statusDot, styles.dotOk)}
                  ></span>
                  <span>citygrants.gov/opportunities</span>
                  <span className={styles.sourceMeta}>· 18 records</span>
                </span>
                <span className={styles.sourceStatusPill}>
                  <span
                    className={classes(styles.statusDot, styles.dotOk)}
                  ></span>
                  <span>funding.northstate.edu/grants</span>
                  <span className={styles.sourceMeta}>· 12 records</span>
                </span>
              </div>
            </div>

            <Table
              variant="plain"
              className={styles.wsTable}
              containerProps={{ className: styles.wsTableWrap }}
            >
              <TableHeader>
                <TableRow>
                  <TableHead>Title</TableHead>
                  <TableHead>Organization</TableHead>
                  <TableHead>Deadline</TableHead>
                  <TableHead>Source</TableHead>
                </TableRow>
              </TableHeader>
              <TableBody>
                {landingRecords.map((record, index) => (
                  <TableRow
                    key={record.title}
                    className={motion.heroRow}
                    style={{ "--landing-row-index": index } as CSSProperties}
                  >
                    <TableCell className={styles.cellTitle}>
                      {record.title}
                    </TableCell>
                    <TableCell>{record.organization}</TableCell>
                    <TableCell className={styles.cellDeadline}>
                      {record.deadline}
                    </TableCell>
                    <TableCell>
                      <span className={styles.sourceTag}>{record.host}</span>
                    </TableCell>
                  </TableRow>
                ))}
              </TableBody>
            </Table>
            <LandingMobileRecords />
          </div>
        </div>
      </div>
    </div>
  );
}
