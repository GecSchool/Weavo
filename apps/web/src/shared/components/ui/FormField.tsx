import type { ReactNode } from "react";
import { Label } from "./Label";
import { hintStyle } from "./fieldStyles";

const styles = {
  field: "grid gap-2 font-ui",
  error: "text-destructive-hover text-body-sm",
  // Offset the field's grid gap so the slot fits within the form's spacing.
  reservedError: "-mt-2 box-border min-h-6 py-0.5 wrap-anywhere",
};

type FormFieldProps = {
  id: string;
  label: ReactNode;
  labelAction?: ReactNode;
  labelClassName?: string;
  hint?: ReactNode;
  error?: ReactNode;
  reserveErrorSpace?: boolean;
  required?: boolean;
  children: (props: {
    id: string;
    "aria-describedby"?: string;
    "aria-invalid"?: true;
    required?: boolean;
  }) => ReactNode;
};

export function FormField({
  id,
  label,
  labelAction,
  labelClassName,
  hint,
  error,
  reserveErrorSpace,
  required,
  children,
}: FormFieldProps) {
  const hintId = hint ? `${id}-hint` : undefined;
  const errorId = error ? `${id}-error` : undefined;
  const describedBy = [hintId, errorId].filter(Boolean).join(" ") || undefined;
  const fieldLabel = (
    <Label htmlFor={id} className={labelClassName}>
      {label}
      {required && <span aria-hidden="true"> *</span>}
    </Label>
  );

  return (
    <div className={styles.field}>
      {labelAction ? (
        <div className="flex flex-wrap items-baseline justify-between gap-x-3 gap-y-1">
          {fieldLabel}
          {labelAction}
        </div>
      ) : (
        fieldLabel
      )}
      {children({
        id,
        "aria-describedby": describedBy,
        "aria-invalid": error ? true : undefined,
        required,
      })}
      {hint && (
        <div id={hintId} className={hintStyle}>
          {hint}
        </div>
      )}
      {(error || reserveErrorSpace) && (
        <div
          id={errorId}
          className={
            reserveErrorSpace
              ? `${styles.error} ${styles.reservedError}`
              : styles.error
          }
        >
          {error}
        </div>
      )}
    </div>
  );
}
