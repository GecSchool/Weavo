import {
  editVerificationCode,
  getVerificationCodeSlot,
  verificationCodeLength,
} from "../model/verificationCode";
import { useRef, useState } from "react";
import { classes } from "@/shared/components/ui/classNames";
import { FormField } from "@/shared/components/ui/FormField";
import type { FormFeedback } from "@/shared/components/ui/FormFieldFeedback";

type VerificationCodeProps = {
  value: string;
  onChange: (value: string) => void;
  disabled: boolean;
  readOnly: boolean;
  message?: FormFeedback["message"];
};

export function VerificationCode({
  value,
  onChange,
  disabled,
  readOnly,
  message,
}: VerificationCodeProps) {
  const inputRef = useRef<HTMLInputElement>(null);
  const [cursor, setCursor] = useState(value.length);
  const activeSlot = getVerificationCodeSlot(cursor, value.length);
  const invalid = message?.kind === "field-error";

  function selectDigit(input: HTMLInputElement, index: number, length: number) {
    const start = getVerificationCodeSlot(index, length);
    input.setSelectionRange(start, Math.min(start + 1, length));
    setCursor(start);
  }

  function updateCode(input: HTMLInputElement, code: string, index: number) {
    if (input.value !== code) {
      input.value = code;
    }
    if (code !== value) onChange(code);
    selectDigit(input, index, code.length);
  }

  function focusDigit(index: number) {
    const input = inputRef.current;
    if (!input || disabled || readOnly) return;
    input.focus();
    selectDigit(input, index, value.length);
  }

  return (
    <FormField
      id="verification-code"
      label="Verification code"
      feedback={{ message, lines: 2 }}
    >
      {(field) => (
        <div className="group relative w-full min-w-0">
          <div
            aria-hidden="true"
            className="grid gap-2"
            style={{
              gridTemplateColumns: `repeat(${verificationCodeLength}, minmax(0, 1fr))`,
            }}
          >
            {Array.from({ length: verificationCodeLength }, (_, index) => (
              <span
                key={index}
                className={classes(
                  "grid aspect-square min-h-auth-code-cell-compact w-full place-items-center rounded-md border border-solid text-body-sm sm:min-h-auth-code-cell",
                  !disabled && !readOnly && "cursor-text",
                  invalid ? "border-destructive" : "border-input",
                  index === activeSlot &&
                    (invalid
                      ? "group-focus-within:ring-1 group-focus-within:ring-destructive"
                      : "group-focus-within:border-foreground group-focus-within:ring-1 group-focus-within:ring-foreground"),
                )}
                onClick={() => focusDigit(index)}
              >
                {value[index]}
              </span>
            ))}
          </div>
          <input
            {...field}
            ref={inputRef}
            type="text"
            inputMode="numeric"
            autoComplete="one-time-code"
            autoFocus={!disabled}
            required
            value={value}
            disabled={disabled}
            readOnly={readOnly}
            className="pointer-events-none absolute inset-0 size-full p-0 opacity-0"
            onSelect={(event) =>
              setCursor(event.currentTarget.selectionStart ?? value.length)
            }
            onKeyDown={(event) => {
              const { key, currentTarget, altKey, ctrlKey, metaKey, shiftKey } =
                event;
              if (readOnly || altKey || ctrlKey || metaKey || shiftKey) return;
              if (key === "ArrowLeft" || key === "ArrowRight") {
                event.preventDefault();
                selectDigit(
                  currentTarget,
                  (currentTarget.selectionStart ?? value.length) +
                    (key === "ArrowLeft" ? -1 : 1),
                  value.length,
                );
              }
            }}
            onPaste={(event) => {
              event.preventDefault();
              if (readOnly) return;
              const input = event.currentTarget;
              const start = input.selectionStart ?? value.length;
              const draft = editVerificationCode(value, {
                kind: "paste",
                text: event.clipboardData.getData("text"),
                start,
                end: input.selectionEnd ?? start,
              });
              updateCode(input, draft.value, draft.cursor);
            }}
            onChange={(event) => {
              const input = event.currentTarget;
              const native =
                event.nativeEvent instanceof InputEvent
                  ? event.nativeEvent
                  : undefined;
              const draft = editVerificationCode(value, {
                kind: "input",
                text: input.value,
                cursor: input.selectionStart ?? input.value.length,
                inputType: native?.inputType,
                data: native?.data,
              });
              updateCode(input, draft.value, draft.cursor);
            }}
          />
        </div>
      )}
    </FormField>
  );
}
