import type { ReactNode } from "react";
import { classes } from "./classNames";

export type FormFeedback = {
  message?: { kind: "field-error" | "form-error" | "status"; text: ReactNode };
  lines?: 1 | 2;
  reserveSpace?: boolean;
};

export function FormFieldFeedback({
  message,
  lines = 1,
  reserveSpace = true,
  id,
  inline = false,
}: FormFeedback & { id?: string; inline?: boolean }) {
  const text = message && (
    <p
      id={inline ? id : undefined}
      role={inline ? undefined : message.kind === "status" ? "status" : "alert"}
      className={classes(
        "m-0 text-body-sm wrap-anywhere",
        !inline && "motion-safe:animate-fade-in",
        !inline && !reserveSpace && "py-form-feedback-y",
        message.kind === "status"
          ? "text-muted-foreground"
          : message.kind === "field-error"
            ? "text-destructive-hover"
            : "text-destructive",
      )}
    >
      {message.text}
    </p>
  );

  if (inline) return text ?? null;

  if (!reserveSpace) {
    return (
      <div
        id={id}
        className={classes(
          "grid motion-safe:transition-[grid-template-rows] motion-safe:duration-(--duration-ui-fast) motion-safe:ease-out",
          message ? "grid-rows-[1fr]" : "grid-rows-[0fr]",
        )}
      >
        <div className="min-h-0 overflow-hidden">{text}</div>
      </div>
    );
  }

  return (
    <div
      id={id}
      className={
        lines === 2
          ? "min-h-form-feedback-two-lines"
          : "-mt-form-field box-border min-h-form-feedback-line py-form-feedback-y"
      }
    >
      {text}
    </div>
  );
}
