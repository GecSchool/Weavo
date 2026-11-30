import { flushSync } from "react-dom";

export function transitionReviewStep(update: () => void) {
  if (
    !document.startViewTransition ||
    !window.CSS?.supports(
      "selector(:active-view-transition-type(analysis-review-step))",
    ) ||
    !window.matchMedia("(prefers-reduced-motion: no-preference)").matches
  ) {
    update();
    return;
  }

  document.startViewTransition({
    types: ["analysis-review-step"],
    update: () => flushSync(update),
  });
}
