import { createContext, useContext } from "react";
import type { useAnalysisReviewFlow } from "./useAnalysisReviewFlow";

export const AnalysisReviewContext = createContext<ReturnType<
  typeof useAnalysisReviewFlow
> | null>(null);

export function useAnalysisReviewContext() {
  const review = useContext(AnalysisReviewContext);
  if (review === null)
    throw new Error("AnalysisReview must wrap its sections.");
  return review;
}
