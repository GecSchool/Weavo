"use client";

import { useState } from "react";
import { Button } from "@/shared/components/ui/Button";
import {
  Table,
  TableBody,
  TableCell,
  TableHead,
  TableHeader,
  TableRow,
} from "@/shared/components/ui/Table";
import {
  getPreviewRecords,
  recordFilters,
  type LandingRecordFilter,
} from "../model/landingRecords";
import { useLandingFilterIndicator } from "../model/useLandingFilterIndicator";
import styles from "./landing.module.css";
import motion from "./landingMotion.module.css";

export function LandingRecordsPreview() {
  const [selection, setSelection] = useState<LandingRecordFilter | null>(null);
  const filter = selection ?? "all";
  const visibleRecords = getPreviewRecords(filter);
  const filterGroup = useLandingFilterIndicator(filter);

  function selectFilter(source: LandingRecordFilter) {
    if (source === filter) return;

    setSelection(source);
  }

  return (
    <div className={styles.browseBox}>
      <div className={styles.browseToolbar}>
        <div
          className={styles.filterPills}
          ref={filterGroup}
          role="group"
          aria-label="Filter grants by source"
        >
          <span className={styles.filterIndicator} aria-hidden="true" />
          {recordFilters.map(({ source, label }) => (
            <Button
              key={source}
              type="button"
              size="sm"
              variant="ghost"
              aria-pressed={filter === source}
              className={styles.filterPill}
              onClick={() => selectFilter(source)}
            >
              {label}
            </Button>
          ))}
        </div>
        <span className={styles.sortIndicator}>Sorted by Deadline &uarr;</span>
      </div>
      <Table variant="plain" className={styles.miniTable}>
        <TableHeader>
          <TableRow>
            <TableHead>Title</TableHead>
            <TableHead>Organization</TableHead>
            <TableHead>Deadline</TableHead>
          </TableRow>
        </TableHeader>
        <TableBody
          key={filter}
          className={selection !== null ? motion.filterRows : undefined}
        >
          {visibleRecords.map((record) => (
            <TableRow key={record.title}>
              <TableCell>{record.title}</TableCell>
              <TableCell>{record.organization}</TableCell>
              <TableCell>{record.deadline}</TableCell>
            </TableRow>
          ))}
        </TableBody>
      </Table>
    </div>
  );
}
