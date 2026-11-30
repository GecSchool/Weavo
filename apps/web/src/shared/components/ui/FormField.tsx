import type { ReactNode } from "react";
import { FormFieldFeedback, type FormFeedback } from "./FormFieldFeedback";
import { Label } from "./Label";
import { hintStyle } from "./fieldStyles";

const styles = {
  field: "grid gap-form-field font-ui",
};

type FormFieldProps = {
  id: string;
  label: ReactNode;
  labelAction?: ReactNode;
  labelClassName?: string;
  hint?: ReactNode;
  error?: ReactNode;
  feedback?: FormFeedback;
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
  feedback,
  required,
  children,
}: FormFieldProps) {
  const hintId = hint ? `${id}-hint` : undefined;
  const errorId = error ? `${id}-error` : undefined;
  const feedbackId =
    feedback?.message?.kind === "field-error" ? `${id}-feedback` : undefined;
  const describedBy =
    [hintId, errorId, feedbackId].filter(Boolean).join(" ") || undefined;
  const fieldLabel = (
    <Label htmlFor={id} className={labelClassName}>
      {label}
      {required && <span aria-hidden="true"> *</span>}
    </Label>
  );

  const content = (
    <>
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
        "aria-invalid": error || feedbackId ? true : undefined,
        required,
      })}
      {hint && (
        <div id={hintId} className={hintStyle}>
          {hint}
        </div>
      )}
      {error && (
        <FormFieldFeedback
          id={errorId}
          message={{ kind: "field-error", text: error }}
          inline
        />
      )}
    </>
  );
  const expandsFeedback = feedback?.reserveSpace === false;

  return (
    <div className={expandsFeedback ? "grid font-ui" : styles.field}>
      {expandsFeedback ? (
        <div className={styles.field}>{content}</div>
      ) : (
        content
      )}
      {feedback && <FormFieldFeedback {...feedback} id={feedbackId} />}
    </div>
  );
}
