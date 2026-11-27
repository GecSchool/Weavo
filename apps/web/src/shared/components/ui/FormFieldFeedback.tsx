import { classes } from "./classNames";

export type FormFeedback = {
  message?: { kind: "field-error" | "form-error" | "status"; text: string };
  lines?: 1 | 2;
};

export function FormFieldFeedback({
  message,
  lines = 1,
  id,
}: FormFeedback & { id?: string }) {
  return (
    <div
      id={id}
      className={lines === 2 ? "min-h-10" : "-mt-2 box-border min-h-6 py-0.5"}
    >
      {message && (
        <p
          role={message.kind === "status" ? "status" : "alert"}
          className={classes(
            "m-0 text-body-sm wrap-anywhere motion-safe:animate-fade-in",
            message.kind === "status"
              ? "text-muted-foreground"
              : message.kind === "field-error"
                ? "text-destructive-hover"
                : "text-destructive",
          )}
        >
          {message.text}
        </p>
      )}
    </div>
  );
}
