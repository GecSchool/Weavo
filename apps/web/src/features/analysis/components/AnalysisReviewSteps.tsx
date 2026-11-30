import { Button, buttonClasses } from "@/shared/components/ui/Button";
import { reviewSteps } from "../model/useAnalysisReview";

export function AnalysisReviewSteps({
  step,
  freeNavigation = false,
  furthestStep = step,
  onSelect,
  disabled,
  compact,
}: {
  step: number;
  freeNavigation?: boolean;
  furthestStep?: number;
  onSelect?: (step: number) => void;
  disabled?: boolean;
  compact?: boolean;
}) {
  const sizing = `w-full gap-1 px-1 font-normal @3xl:px-2 ${compact ? "" : "h-10"}`;

  return (
    <nav
      aria-label="Review steps"
      className={`@container grid min-w-0 content-start gap-2 ${compact ? "lg:min-h-analysis-review-steps" : ""}`}
    >
      <p className="m-0 text-body-xs-relaxed text-muted-foreground">
        <span className="@3xl:hidden">
          Step {step + 1} of {reviewSteps.length} · {reviewSteps[step]}
        </span>
        <span className="hidden @3xl:inline">Review steps</span>
      </p>
      <ol className="m-0 grid list-none grid-cols-5 gap-1 p-0 @3xl:gap-2">
        {reviewSteps.map((label, index) => {
          const current = index === step ? "step" : undefined;
          const upcoming = !freeNavigation && index > furthestStep;
          const variant = current ? "default" : "secondary";
          const appearance = upcoming
            ? "border-border bg-transparent text-muted-foreground disabled:hover:bg-transparent"
            : "";
          const className = `${sizing} ${appearance}`;
          const caption = (
            <>
              {index + 1}{" "}
              <span className="sr-only @3xl:not-sr-only">{label}</span>
            </>
          );

          return (
            <li key={label} className="min-w-0">
              {onSelect ? (
                <Button
                  aria-current={current}
                  aria-label={`${index + 1} ${label}`}
                  variant={variant}
                  className={`${className} disabled:cursor-default disabled:[opacity:1]`}
                  onClick={() => onSelect(index)}
                  disabled={disabled || upcoming || index === step}
                >
                  {caption}
                </Button>
              ) : (
                <span
                  aria-current={current}
                  className={buttonClasses({
                    variant,
                    className: `${className} pointer-events-none`,
                  })}
                >
                  {caption}
                </span>
              )}
            </li>
          );
        })}
      </ol>
    </nav>
  );
}
