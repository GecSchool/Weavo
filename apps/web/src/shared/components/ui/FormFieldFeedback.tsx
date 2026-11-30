import type { ReactNode } from "react";
import { classes } from "./classNames";

export type FormFeedback = {
  message?: { kind: "field-error" | "form-error" | "status"; text: ReactNode };
  lines?: 1 | 2;
};

export function FormFieldFeedback({
  message,
  lines = 1,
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
