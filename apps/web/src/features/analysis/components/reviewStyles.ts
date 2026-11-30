import { buttonClasses } from "@/shared/components/ui/Button";

export { sectionTitle as heading } from "@/shared/components/workspaceStyles";
export const muted = "m-0 text-body-sm leading-body-sm text-muted-foreground";
export const quiet = "justify-self-start";
export { pageTitle as titleClass } from "@/shared/components/workspaceStyles";
export const outlineLink = buttonClasses({
  variant: "outline",
  className: "w-fit no-underline",
});

export const sourceReviewIntro =
  "Review each source. You can retry or exclude a failed source.";
export const initialReviewIntro = "Review the analysis result for each source.";
