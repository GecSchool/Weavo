"use client";

import type { ReactNode } from "react";
import {
  useAnalysisReviewFlow,
  type AnalysisReviewProps,
} from "../model/useAnalysisReviewFlow";
import { AnalysisDraftReview } from "./AnalysisDraftReview";
import { AnalysisReviewStatus } from "./AnalysisReviewStatus";

export function AnalysisReview({
  children,
  ...props
}: AnalysisReviewProps & { children?: ReactNode }) {
  const { showStatus, status, ...draft } = useAnalysisReviewFlow(props);
  if (showStatus) return <AnalysisReviewStatus {...status} />;
  return <AnalysisDraftReview draft={draft}>{children}</AnalysisDraftReview>;
}
