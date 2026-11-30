import { fireEvent, render, screen, waitFor } from "@testing-library/react";
import { beforeEach, describe, expect, it, vi } from "vitest";
import { ApiError } from "@/shared/types/ApiError";
import { QueryProvider } from "@/shared/providers/QueryProvider";
import SignUpPage from "@/app/signup/page";
import ResetPasswordPage from "@/app/reset-password/page";

const { sendCode, confirmCode, submitPassword, forget } = vi.hoisted(() => ({
  sendCode: vi.fn(),
  confirmCode: vi.fn(),
  submitPassword: vi.fn(),
  forget: vi.fn(),
}));

vi.mock("../model/AuthProvider", () => ({
  useAuthRuntime: () => ({
    account: { sendCode, confirmCode, submitPassword },
    session: { forget },
  }),
}));

function fill(label: string, value: string) {
  fireEvent.change(screen.getByLabelText(label, { exact: true }), {
    target: { value },
  });
}

function click(name: string) {
  fireEvent.click(screen.getByRole("button", { name }));
}

describe("email verification", () => {
  beforeEach(() => vi.resetAllMocks());

  it("replaces an expired signup code before sending the password and proof", async () => {
    sendCode.mockResolvedValue(undefined);
    const verification = Promise.withResolvers<string>();
    confirmCode
      .mockReturnValueOnce(verification.promise)
      .mockResolvedValue("signup-proof");
    submitPassword.mockResolvedValue(undefined);
    render(
      <QueryProvider>
        <SignUpPage />
      </QueryProvider>,
    );

    click("Send verification code");
    expect(await screen.findByRole("alert")).toHaveTextContent(
      "Enter a valid email address",
    );
    fill("Email address", "user@example.test");
    click("Send verification code");
    await screen.findByText("Check your inbox");
    fill("Verification code", "001233");
    const code = screen.getByLabelText<HTMLInputElement>("Verification code");
    fireEvent.click(screen.getByText("2", { exact: true }));
    expect(code).toHaveFocus();
    expect(code.selectionStart).toBe(3);
    expect(code.selectionEnd).toBe(4);
    fireEvent.input(code, {
      inputType: "deleteContentBackward",
      target: { value: "00133", selectionStart: 3, selectionEnd: 3 },
    });
    expect(code).toHaveValue("001 33");
    fireEvent.input(code, {
      inputType: "deleteContentBackward",
      target: { value: "00133", selectionStart: 3, selectionEnd: 3 },
    });
    expect(code).toHaveValue("001 33");
    expect(code.selectionStart).toBe(2);
    expect(code.selectionEnd).toBe(3);
    click("Verify email");
    expect(await screen.findByRole("alert")).toHaveTextContent(
      "Enter the 6-digit code.",
    );
    expect(confirmCode).not.toHaveBeenCalled();

    fill("Verification code", "001233");
    click("Verify email");
    expect(
      await screen.findByRole("button", { name: "Please wait…" }),
    ).toBeDisabled();
    expect(code).toBeEnabled();
    expect(code).toHaveAttribute("readonly");
    expect(code).toHaveValue("001233");
    verification.reject(
      new ApiError({
        kind: "http",
        status: 410,
        code: "CODE_EXPIRED",
        message: "Code expired",
        retryable: false,
      }),
    );
    expect(await screen.findByRole("alert")).toHaveTextContent(
      /request a new code/i,
    );
    expect(submitPassword).not.toHaveBeenCalled();
    click("Resend code");
    await waitFor(() =>
      expect(screen.getByLabelText("Verification code")).toHaveValue(""),
    );
    expect(sendCode).toHaveBeenCalledTimes(2);
    fireEvent.paste(code, {
      clipboardData: { getData: () => "001 234" },
    });
    expect(code).toHaveValue("001234");
    click("Verify email");
    await screen.findByText("Set your password");
    expect(confirmCode).toHaveBeenLastCalledWith("signup", {
      email: "user@example.test",
      code: "001234",
    });

    fill("Password", "StrongPassword7!");
    fill("Confirm password", "different");
    click("Create account");
    expect(await screen.findByRole("alert")).toHaveTextContent(
      "Passwords don’t match",
    );
    expect(submitPassword).not.toHaveBeenCalled();
    fill("Confirm password", "StrongPassword7!");
    click("Create account");
    await screen.findByRole("heading", { name: "Account created" });
    expect(submitPassword).toHaveBeenCalledWith("signup", {
      email: "user@example.test",
      password: "StrongPassword7!",
      proof: "signup-proof",
    });
    expect(
      screen.getByRole("link", { name: "Back to sign in" }),
    ).toHaveAttribute("href", "/login");
  });

  const resetProofFailures = [
    ["a lost response", new Error("Response lost")],
    [
      "an expired proof",
      new ApiError({
        kind: "http",
        status: 410,
        code: "PROOF_EXPIRED",
        message: "Proof expired",
        retryable: false,
      }),
    ],
  ] as const;

  it.each(resetProofFailures)("re-verifies after %s", async (_, failure) => {
    sendCode.mockResolvedValue(undefined);
    confirmCode
      .mockResolvedValueOnce("earlier-proof")
      .mockResolvedValueOnce("fresh-proof");
    submitPassword.mockRejectedValueOnce(failure).mockResolvedValue(undefined);
    render(
      <QueryProvider>
        <ResetPasswordPage />
      </QueryProvider>,
    );

    fill("Email address", "user@example.test");
    click("Send verification code");
    await screen.findByText(/If an account exists for this email/);
    fill("Verification code", "000123");
    click("Continue");
    await screen.findByText("Choose a new password");
    fill("New password", "StrongPassword7!");
    fill("Confirm new password", "StrongPassword7!");
    click("Reset password");

    expect(await screen.findByRole("alert")).toHaveTextContent(
      "We couldn’t confirm the password update",
    );
    expect(screen.getByLabelText("Verification code")).toBeDisabled();
    click("Resend code");
    await waitFor(() =>
      expect(screen.getByLabelText("Verification code")).toBeEnabled(),
    );
    expect(sendCode).toHaveBeenCalledTimes(2);
    fill("Verification code", "000567");
    click("Continue");
    await screen.findByText("Choose a new password");
    fill("New password", "StrongPassword9?");
    fill("Confirm new password", "StrongPassword9?");
    click("Reset password");
    await screen.findByRole("heading", { name: "Password updated" });
    expect(forget).toHaveBeenCalledOnce();
    expect(submitPassword.mock.calls.map(([, input]) => input.proof)).toEqual([
      "earlier-proof",
      "fresh-proof",
    ]);
  });

  it("clears the code after an uncertain resend or confirmation and waits for a fresh request", async () => {
    sendCode
      .mockResolvedValueOnce(undefined)
      .mockRejectedValueOnce(
        new ApiError({
          kind: "http",
          status: 503,
          code: "UNAVAILABLE",
          message: "Email provider unavailable",
          retryable: true,
        }),
      )
      .mockResolvedValue(undefined);
    confirmCode
      .mockRejectedValueOnce(
        new ApiError({
          kind: "http",
          status: 400,
          code: "INVALID_CODE",
          message: "Invalid code",
          retryable: false,
        }),
      )
      .mockRejectedValueOnce(
        new ApiError({
          kind: "network",
          code: "NETWORK_ERROR",
          message: "Missing confirmation response",
          retryable: true,
        }),
      )
      .mockResolvedValueOnce("reset-proof");
    render(
      <QueryProvider>
        <ResetPasswordPage />
      </QueryProvider>,
    );
    fill("Email address", "user@example.test");
    click("Send verification code");
    await screen.findByRole("heading", { name: "Enter your code" });
    fill("Verification code", "000001");
    click("Resend code");
    expect(await screen.findByRole("alert")).toHaveTextContent(
      /confirm the resend/,
    );
    const code = screen.getByLabelText("Verification code");
    const continueButton = screen.getByRole("button", { name: "Continue" });
    expect(code).toBeDisabled();
    expect(code).toHaveValue("");
    expect(continueButton).toBeDisabled();
    expect(confirmCode).not.toHaveBeenCalled();

    click("Resend code");
    await waitFor(() => expect(code).toBeEnabled());
    fill("Verification code", "000002");
    click("Continue");
    expect(await screen.findByRole("alert")).toHaveTextContent(
      /couldn’t be verified/,
    );
    expect(code).toBeEnabled();
    fill("Verification code", "000003");
    click("Continue");
    expect(await screen.findByRole("alert")).toHaveTextContent(
      /could not be confirmed/,
    );
    expect(code).toHaveValue("");
    expect(code).toBeDisabled();
    expect(continueButton).toBeDisabled();

    click("Resend code");
    await waitFor(() => expect(code).toBeEnabled());
    fill("Verification code", "000004");
    click("Continue");
    expect(
      await screen.findByRole("heading", { name: "Choose a new password" }),
    ).toBeVisible();
    expect(confirmCode.mock.calls.map(([, input]) => input.code)).toEqual([
      "000002",
      "000003",
      "000004",
    ]);
    expect(submitPassword).not.toHaveBeenCalled();
  });

  it.each([
    [
      "signup",
      "Verify email",
      "Password",
      "Confirm password",
      "Create account",
      "Account created",
    ],
    [
      "reset",
      "Continue",
      "New password",
      "Confirm new password",
      "Reset password",
      "Password updated",
    ],
  ] as const)(
    "reuses the unconsumed proof after INVALID_PASSWORD in %s",
    async (purpose, verify, password, confirmation, submit, complete) => {
      sendCode.mockResolvedValue(undefined);
      confirmCode.mockResolvedValue("verification-proof");
      submitPassword
        .mockRejectedValueOnce(
          new ApiError({
            kind: "http",
            status: 422,
            code: "INVALID_PASSWORD",
            message: "Password policy",
            retryable: false,
          }),
        )
        .mockResolvedValue(undefined);
      render(
        <QueryProvider>
          {purpose === "signup" ? <SignUpPage /> : <ResetPasswordPage />}
        </QueryProvider>,
      );
      fill("Email address", "user@example.test");
      click("Send verification code");
      await screen.findByLabelText("Verification code");
      fill("Verification code", "000123");
      click(verify);
      const input = await screen.findByLabelText(password);
      fill(password, "InitialPassword7!");
      fill(confirmation, "InitialPassword7!");
      click(submit);
      expect(await screen.findByRole("alert")).toHaveTextContent(
        /choose another password/i,
      );
      expect(input).toHaveValue("InitialPassword7!");
      fill(password, "CorrectedPassword9?");
      fill(confirmation, "CorrectedPassword9?");
      click(submit);
      expect(
        await screen.findByRole("heading", { name: complete }),
      ).toBeVisible();
      expect(confirmCode).toHaveBeenCalledTimes(1);
      expect(sendCode).toHaveBeenCalledTimes(1);
      expect(submitPassword.mock.calls.map(([, input]) => input.proof)).toEqual(
        ["verification-proof", "verification-proof"],
      );
    },
  );
});
