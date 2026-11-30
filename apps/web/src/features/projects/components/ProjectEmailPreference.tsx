import { Skeleton } from "@/shared/components/ui/Skeleton";
import { useId } from "react";
import { Checkbox } from "@/shared/components/ui/Checkbox";
import { classes } from "@/shared/components/ui/classNames";

export function ProjectEmailPreference({
  checked,
  onChange,
  disabled,
  layout = "compact",
  className,
  pending = false,
}: {
  checked: boolean;
  onChange: (checked: boolean) => void;
  disabled?: boolean;
  layout?: "compact" | "block";
  className?: string;
  pending?: boolean;
}) {
  const id = useId();
  const descriptionId = `${id}-description`;
  const block = layout === "block";
  return (
    <div
      className={classes("grid content-start gap-1 text-body-sm", className)}
    >
      <label
        className={
          block
            ? "flex items-start gap-3 text-label-sm"
            : "flex items-center gap-2 text-label-sm"
        }
        htmlFor={pending ? undefined : id}
      >
        {pending ? (
          <Skeleton className="size-5" />
        ) : (
          <Checkbox
            id={id}
            checked={checked}
            disabled={disabled}
            aria-describedby={descriptionId}
            onChange={(event) => onChange(event.currentTarget.checked)}
          />
        )}
        Email me when action is needed
      </label>
      <p
        id={descriptionId}
        className={
          block
            ? "m-0 pl-8 text-body-xs text-muted-foreground"
            : "m-0 text-body-xs text-muted-foreground"
        }
      >
        Get notified about issues or changes that need your review.
      </p>
    </div>
  );
}
