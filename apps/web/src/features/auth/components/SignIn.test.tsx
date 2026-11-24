import { AxiosError, type InternalAxiosRequestConfig } from "axios";
import { fireEvent, render, screen, waitFor } from "@testing-library/react";
import { describe, expect, it, vi } from "vitest";
import { QueryProvider } from "@/shared/providers/QueryProvider";
import { AuthProvider } from "../model/AuthProvider";
import LoginPage from "@/app/login/page";

const { replace, loginAttempts } = vi.hoisted(() => ({
  replace: vi.fn(),
  loginAttempts: vi.fn(),
}));

vi.mock("next/navigation", () => ({ useRouter: () => ({ replace }) }));

vi.mock("@/shared/services/apiClients", async (importOriginal) => {
  const actual =
    await importOriginal<typeof import("@/shared/services/apiClients")>();
  return {
    ...actual,
    createWeavoClients(
      configure?: Parameters<typeof actual.createWeavoClients>[0],
    ) {
      return actual.createWeavoClients((client, service) => {
        configure?.(client, service);
        client.defaults.adapter = async (
          config: InternalAxiosRequestConfig,
        ) => {
          const response = {
            config,
            status: 200,
            statusText: "OK",
            data: {},
            headers: {},
          };
          if (config.url === "/auth/v1/login") {
            const credentials = JSON.parse(String(config.data));
            loginAttempts(credentials);
            if (credentials.password === "good-password") {
              return {
                ...response,
                data: { access_token: "token", csrf_token: "csrf" },
              };
            }
          }
          throw new AxiosError(
            "Unauthorized",
            "ERR_BAD_REQUEST",
            config,
            null,
            {
              ...response,
              status: 401,
            },
          );
        };
      });
    },
  };
});

const login = await LoginPage({
  searchParams: Promise.resolve({ next: "/projects/example/data" }),
});

describe("SignInScreen", () => {
  it("validates input, displays invalid credentials, and returns to the protected destination", async () => {
    render(
      <QueryProvider>
        <AuthProvider>{login}</AuthProvider>
      </QueryProvider>,
    );
    const submit = screen.getByRole("button", { name: "Sign in" });
    await waitFor(() => expect(submit).toBeEnabled());
    fireEvent.click(submit);
    expect(
      await screen.findByText("Enter a valid email address."),
    ).toBeVisible();
    expect(loginAttempts).not.toHaveBeenCalled();

    fireEvent.change(screen.getByLabelText("Email address"), {
      target: { value: " user@example.test " },
    });
    fireEvent.change(screen.getByLabelText("Password"), {
      target: { value: "wrong-password" },
    });
    fireEvent.click(submit);
    expect(await screen.findByRole("alert")).toHaveTextContent(
      "Email or password is incorrect.",
    );
    expect(screen.getByLabelText("Password")).toHaveAttribute(
      "aria-invalid",
      "true",
    );
    expect(screen.getByLabelText("Email address")).toHaveValue(
      "user@example.test",
    );

    fireEvent.change(screen.getByLabelText("Password"), {
      target: { value: "good-password" },
    });
    fireEvent.click(submit);
    await waitFor(() =>
      expect(replace).toHaveBeenCalledWith("/projects/example/data"),
    );
    expect(loginAttempts).toHaveBeenCalledTimes(2);
  });
});
