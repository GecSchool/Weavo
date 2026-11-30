import { useState } from "react";
import { useUnsavedChanges } from "@/shared/model/useUnsavedChanges";
import type { useAnalysisReview } from "./useAnalysisReview";
import { transitionReviewStep } from "./transitionReviewStep";

export function useReviewNavigation(
  review: Pick<ReturnType<typeof useAnalysisReview>, "step" | "setStep">,
  settingsDraft: boolean,
) {
  const [sourceUrl, setSourceUrl] = useState("");
  const unsaved = useUnsavedChanges(!!sourceUrl);
  function selectStep(step: number) {
    if (step === review.step || !unsaved.confirmNavigation()) return;
    transitionReviewStep(() => {
      setSourceUrl("");
      review.setStep(step, settingsDraft);
    });
  }
  return { sourceUrl, setSourceUrl, unsaved, selectStep };
}
