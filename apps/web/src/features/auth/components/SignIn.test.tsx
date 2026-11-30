import { AxiosError, type InternalAxiosRequestConfig } from "axios";
import { fireEvent, render, screen, waitFor } from "@testing-library/react";
import { describe, expect, it, vi } from "vitest";
import { AppProviders } from "@/app/AppProviders";
import LoginPage from "@/app/login/page";
import { RequireSession } from "./RequireSession";

const { replace, loginAttempts, route } = vi.hoisted(() => ({
  replace: vi.fn(),
  loginAttempts: vi.fn(),
  route: { pathname: "/login" },
}));

vi.mock("next/navigation", () => {
  const router = { replace };
  return { useRouter: () => router, usePathname: () => route.pathname };
});

vi.mock("@/shared/services/apiClients", async (importOriginal) => {
  const actual =
    await importOriginal<typeof import("@/shared/services/apiClients")>();
  return {
    ...actual,
    createWeavoClient(
      configure?: Parameters<typeof actual.createWeavoClient>[0],
    ) {
      return actual.createWeavoClient((client) => {
        configure?.(client);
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
            await loginAttempts(credentials);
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
    const view = render(<AppProviders>{login}</AppProviders>);
    const submit = screen.getByRole("button", { name: "Sign in" });
    await waitFor(() => expect(submit).toBeEnabled());
    fireEvent.click(submit);
    expect(
      await screen.findByText("Enter a valid email address."),
    ).toBeVisible();
    expect(loginAttempts).not.toHaveBeenCalled();

    const email = screen.getByLabelText("Email address");
    const password = screen.getByLabelText("Password");
    const attempt = Promise.withResolvers<void>();
    loginAttempts.mockReturnValueOnce(attempt.promise);
    fireEvent.change(email, {
      target: { value: " user@example.test " },
    });
    fireEvent.change(password, {
      target: { value: "wrong-password" },
    });
    fireEvent.click(submit);
    expect(
      await screen.findByRole("button", { name: "Signing in…" }),
    ).toBeDisabled();
    for (const input of [email, password]) {
      expect(input).toBeEnabled();
      expect(input).toHaveAttribute("readonly");
    }
    attempt.resolve();
    expect(await screen.findByRole("alert")).toHaveTextContent(
      "Email or password is incorrect.",
    );
    expect(password).toHaveAttribute("aria-invalid", "true");
    expect(password).not.toHaveAttribute("readonly");
    expect(email).toHaveValue("user@example.test");
    expect(submit).toBeEnabled();

    fireEvent.change(password, {
      target: { value: "good-password" },
    });
    loginAttempts.mockRejectedValueOnce(new Error("Unavailable"));
    fireEvent.click(submit);
    expect(await screen.findByRole("alert")).toHaveTextContent(
      "We couldn’t sign you in. Try again.",
    );
    expect(password).not.toHaveAttribute("aria-invalid");

    fireEvent.click(submit);
    await waitFor(() =>
      expect(replace).toHaveBeenCalledWith("/projects/example/data"),
    );
    expect(loginAttempts).toHaveBeenCalledTimes(3);

    route.pathname = "/projects/example/data";
    view.rerender(
      <AppProviders>
        <RequireSession>
          <main>Protected content</main>
        </RequireSession>
      </AppProviders>,
    );
    const main = await screen.findByRole("main");
    const animationClass = "motion-safe:animate-sign-in-destination";
    expect(main.parentElement).toHaveClass(animationClass);
    // React uses the prefixed event in jsdom because AnimationEvent is missing.
    const animationEnd = Object.assign(
      new Event("webkitAnimationEnd", { bubbles: true }),
      { animationName: "content-enter" },
    );
    fireEvent(main, animationEnd);
    await waitFor(() =>
      expect(main.parentElement).not.toHaveClass(animationClass),
    );
  });
});
