export const verificationCodeLength = 6;

export function getVerificationCodeSlot(index: number, length: number) {
  return Math.max(0, Math.min(index, length, verificationCodeLength - 1));
}

function digitsOnly(value: string) {
  return value.replace(/\D/g, "").slice(0, verificationCodeLength);
}

function normalizeDraft(value: string) {
  return value.replace(/[^\d ]/g, "").slice(0, verificationCodeLength);
}

export function isVerificationCode(value: string) {
  return value.length === verificationCodeLength && value === digitsOnly(value);
}

type CodeEdit =
  | { kind: "paste"; text: string; start: number; end: number }
  | {
      kind: "input";
      text: string;
      cursor: number;
      inputType?: string;
      data?: string | null;
    };

function replaceSlots(
  value: string,
  start: number,
  end: number,
  digits: string,
) {
  const length = Math.max(end - start, digits.length);
  const draft =
    value.slice(0, start) +
    digits.padEnd(length, " ") +
    value.slice(start + length);
  return draft.slice(0, verificationCodeLength).trimEnd();
}

function insertDigits(value: string, text: string, start: number, end: number) {
  const digits = digitsOnly(text);
  if (digits.length === verificationCodeLength) {
    return { value: digits, cursor: digits.length };
  }
  if (!digits) return { value, cursor: start };
  return {
    value: replaceSlots(value, start, end, digits),
    cursor: start + digits.length,
  };
}

export function editVerificationCode(value: string, edit: CodeEdit) {
  if (edit.kind === "paste") {
    return insertDigits(value, edit.text, edit.start, edit.end);
  }

  const { text, cursor, data, inputType } = edit;
  const removed = value.length - text.length;
  if (inputType?.startsWith("delete") && removed > 0) {
    const backspaceOnEmpty =
      inputType === "deleteContentBackward" &&
      removed === 1 &&
      value[cursor] === " ";
    return {
      value: replaceSlots(value, cursor, cursor + removed, ""),
      cursor: backspaceOnEmpty ? cursor - 1 : cursor,
    };
  }
  if (data && inputType?.startsWith("insert")) {
    const start = Math.max(0, cursor - data.length);
    return insertDigits(value, data, start, cursor + removed);
  }

  // Programmatic changes and some autofill events supply only the resulting text.
  return {
    value: normalizeDraft(text).trimEnd(),
    cursor: normalizeDraft(text.slice(0, cursor)).length,
  };
}
