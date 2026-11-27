import { describe, expect, it } from "vitest";
import { editVerificationCode, isVerificationCode } from "./verificationCode";

describe("verification code slot editing", () => {
  it("overwrites slots when pasting part of a code", () => {
    expect(
      editVerificationCode("123456", {
        kind: "paste",
        text: "98",
        start: 2,
        end: 3,
      }),
    ).toEqual({ value: "129856", cursor: 4 });
  });

  it("keeps the selected digit when a non-digit is typed", () => {
    expect(
      editVerificationCode("123456", {
        kind: "input",
        inputType: "insertText",
        data: "a",
        text: "12a456",
        cursor: 3,
      }),
    ).toEqual({ value: "123456", cursor: 2 });
  });

  it("keeps later digits in place after deleting and filling a slot", () => {
    const deleted = editVerificationCode("123456", {
      kind: "input",
      inputType: "deleteContentBackward",
      text: "12456",
      cursor: 2,
    });
    expect(deleted).toEqual({ value: "12 456", cursor: 2 });
    expect(isVerificationCode(deleted.value)).toBe(false);
    expect(
      editVerificationCode(deleted.value, {
        kind: "input",
        inputType: "insertText",
        data: "9",
        text: "129456",
        cursor: 3,
      }),
    ).toEqual({ value: "129456", cursor: 3 });
  });

  it("replaces the whole code when pasting six digits", () => {
    expect(
      editVerificationCode("123456", {
        kind: "paste",
        text: "001 234",
        start: 3,
        end: 4,
      }).value,
    ).toBe("001234");
  });
});
