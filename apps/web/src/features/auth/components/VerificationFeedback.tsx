import { classes } from "@/shared/components/ui/classNames";

export function VerificationFeedback({
  text,
  error = false,
  twoLines = false,
}: {
  text?: string;
  error?: boolean;
  twoLines?: boolean;
}) {
  return (
    <div className={twoLines ? "min-h-10" : "min-h-5"}>
      {text && (
        <p
          role={error ? "alert" : "status"}
          className={classes(
            "m-0 text-body-sm wrap-anywhere motion-safe:animate-fade-in",
            error ? "text-destructive-hover" : "text-muted-foreground",
          )}
        >
          {text}
        </p>
      )}
    </div>
  );
}
