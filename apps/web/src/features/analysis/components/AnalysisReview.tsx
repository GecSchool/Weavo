"use client";

import type { ReactNode } from "react";
import {
  useAnalysisReviewFlow,
  type AnalysisReviewProps,
} from "../model/useAnalysisReviewFlow";
import { AnalysisReviewContext } from "../model/analysisReviewContext";

export function AnalysisReview({
  children,
  ...props
}: AnalysisReviewProps & { children: ReactNode }) {
  const review = useAnalysisReviewFlow(props);
  return (
    <AnalysisReviewContext.Provider value={review}>
      {children}
    </AnalysisReviewContext.Provider>
  );
}
