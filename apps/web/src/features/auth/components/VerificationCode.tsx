import {
  normalizeVerificationCode,
  normalizeVerificationDraft,
  verificationCodeLength,
} from "../model/verificationCode";
import { useRef, useState } from "react";
import { classes } from "@/shared/components/ui/classNames";
import { FormField } from "@/shared/components/ui/FormField";
import { VerificationFeedback } from "./VerificationFeedback";

type VerificationCodeProps = {
  value: string;
  onChange: (value: string) => void;
  disabled: boolean;
  readOnly: boolean;
  error?: string;
  notice?: string;
  requestError?: string;
};

export function VerificationCode({
  value,
  onChange,
  disabled,
  readOnly,
  error,
  notice,
  requestError,
}: VerificationCodeProps) {
  const inputRef = useRef<HTMLInputElement>(null);
  const [cursor, setCursor] = useState(value.length);
  const lastIndex = verificationCodeLength - 1;

  function selectDigit(input: HTMLInputElement, index: number, length: number) {
    const start = Math.max(0, Math.min(index, length, lastIndex));
    input.setSelectionRange(start, Math.min(start + 1, length));
    setCursor(start);
  }

  function updateCode(input: HTMLInputElement, code: string, index: number) {
    if (input.value !== code) {
      input.value = code;
    }
    onChange(code);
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
      hint={
        !error && (
          <VerificationFeedback
            text={requestError || notice}
            error={Boolean(requestError)}
            twoLines
          />
        )
      }
      error={error && <VerificationFeedback text={error} error twoLines />}
    >
      {(field) => (
        <div className="group relative w-full min-w-0">
          <div aria-hidden="true" className="grid grid-cols-6 gap-2">
            {Array.from({ length: verificationCodeLength }, (_, index) => (
              <span
                key={index}
                className={classes(
                  "grid h-12 place-items-center rounded-md border border-solid text-body-sm sm:h-auth-code-cell",
                  !disabled && !readOnly && "cursor-text",
                  error ? "border-destructive" : "border-input",
                  index === Math.min(cursor, value.length, lastIndex) &&
                    (error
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
              if (readOnly) return;
              const code = normalizeVerificationCode(
                event.clipboardData.getData("text"),
              );
              if (code.length === verificationCodeLength) {
                event.preventDefault();
                updateCode(event.currentTarget, code, lastIndex);
              }
            }}
            onChange={(event) => {
              const input = event.currentTarget;
              const position = input.selectionStart ?? input.value.length;
              const removed = value.length - input.value.length;
              const edit = event.nativeEvent;

              if (
                edit instanceof InputEvent &&
                edit.inputType.startsWith("delete") &&
                removed > 0
              ) {
                const end = position + removed;
                const draft =
                  value.slice(0, position).padEnd(end, " ") + value.slice(end);
                const backspaceOnEmpty =
                  edit.inputType === "deleteContentBackward" &&
                  removed === 1 &&
                  value[position] === " ";
                updateCode(
                  input,
                  draft.trimEnd(),
                  backspaceOnEmpty ? position - 1 : position,
                );
                return;
              }

              const code = normalizeVerificationDraft(input.value).trimEnd();
              const nextIndex = normalizeVerificationDraft(
                input.value.slice(0, position),
              ).length;
              updateCode(input, code, nextIndex);
            }}
          />
        </div>
      )}
    </FormField>
  );
}
