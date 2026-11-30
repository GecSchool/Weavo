import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { accountKey } from "../model/accountQueries";
import {
  fireEvent,
  render,
  screen,
  waitFor,
  within,
} from "@testing-library/react";
import {
  afterAll,
  beforeAll,
  beforeEach,
  describe,
  expect,
  it,
  vi,
} from "vitest";
import { QueryProvider } from "@/shared/providers/QueryProvider";
import { ApiError } from "@/shared/types/ApiError";
import AccountSettingsPage from "@/app/account/settings/page";

const { getAccount, updateName, withdraw, forget, replace, sessionState } =
  vi.hoisted(() => ({
    getAccount: vi.fn(),
    updateName: vi.fn(),
    withdraw: vi.fn(),
    forget: vi.fn(),
    replace: vi.fn(),
    sessionState: { value: "signedIn" },
  }));

vi.mock("next/navigation", () => ({
  usePathname: () => "/account/settings",
  useRouter: () => ({ replace }),
}));
vi.mock("../model/AuthProvider", () => ({
  useSessionState: () => sessionState.value,
  useAuthRuntime: () => ({
    account: { getAccount, updateName, withdraw },
    session: { forget, ticket: () => ({ generation: 1, accessToken: "test" }) },
  }),
}));

describe("account settings", () => {
  beforeAll(() => {
    Object.defineProperties(HTMLDialogElement.prototype, {
      showModal: {
        configurable: true,
        value(this: HTMLDialogElement) {
          this.open = true;
        },
      },
      close: {
        configurable: true,
        value(this: HTMLDialogElement) {
          this.open = false;
        },
      },
    });
  });

  afterAll(() => {
    Reflect.deleteProperty(HTMLDialogElement.prototype, "showModal");
    Reflect.deleteProperty(HTMLDialogElement.prototype, "close");
  });

  beforeEach(() => {
    vi.clearAllMocks();
    sessionState.value = "signedIn";
  });

  it("shows account settings without requesting or displaying account data before session restore", () => {
    sessionState.value = "checking";
    render(
      <QueryProvider>
        <AccountSettingsPage />
      </QueryProvider>,
    );
    expect(
      screen.getByRole("heading", { name: "Account settings" }),
    ).toBeVisible();
    expect(screen.getByRole("heading", { name: "Profile" })).toBeVisible();
    expect(screen.getByRole("button", { name: "Save name" })).toBeDisabled();
    expect(screen.getByRole("button", { name: "Sign out" })).toBeDisabled();
    expect(
      screen.getByRole("button", { name: "Delete account" }),
    ).toBeDisabled();
    expect(getAccount).not.toHaveBeenCalled();
  });

  it("shows a pending name in the shared account cache and restores it on rejection", async () => {
    const profile = {
      userId: "user",
      email: "user@example.test",
      name: "Original",
    };
    const response = Promise.withResolvers<typeof profile>();
    getAccount.mockResolvedValue(profile);
    updateName.mockReturnValue(response.promise);
    const client = new QueryClient({
      defaultOptions: { queries: { retry: false } },
    });
    render(
      <QueryClientProvider client={client}>
        <AccountSettingsPage />
      </QueryClientProvider>,
    );
    const name = await screen.findByLabelText("Name");
    await waitFor(() => expect(name).toHaveValue("Original"));
    fireEvent.change(name, { target: { value: "Pending name" } });
    fireEvent.click(screen.getByRole("button", { name: "Save name" }));
    await waitFor(() =>
      expect(client.getQueryData(accountKey)).toEqual({
        ...profile,
        name: "Pending name",
      }),
    );
    response.reject(
      new ApiError({
        kind: "http",
        status: 422,
        code: "INVALID_NAME",
        message: "Name rejected.",
        retryable: false,
      }),
    );
    await waitFor(() =>
      expect(client.getQueryData(accountKey)).toEqual(profile),
    );
    expect(name).toHaveValue("Pending name");
  });

  it.each([
    ["a lost response", { kind: "network", code: "NETWORK_ERROR" }],
    ["an HTTP timeout", { kind: "http", code: "REQUEST_TIMEOUT", status: 408 }],
  ] as const)(
    "preserves withdrawal uncertainty after %s",
    async (_, failure) => {
      const profile = {
        userId: "user",
        email: "user@example.test",
        name: "First Name",
      };
      getAccount.mockResolvedValue(profile);
      updateName.mockResolvedValue({ ...profile, name: "New Name" });
      withdraw
        .mockRejectedValueOnce(
          new ApiError({
            ...failure,
            message: "Response lost",
            retryable: true,
          }),
        )
        .mockResolvedValue({ jobId: "job" });
      render(
        <QueryProvider>
          <AccountSettingsPage />
        </QueryProvider>,
      );

      const name = await screen.findByLabelText("Name");
      fireEvent.change(name, { target: { value: "  New Name  " } });
      fireEvent.click(screen.getByRole("button", { name: "Save name" }));
      expect(await screen.findByText("Name saved.")).toBeVisible();
      expect(updateName).toHaveBeenCalledWith("New Name");
      expect(name).toHaveValue("New Name");

      fireEvent.click(screen.getByRole("button", { name: "Delete account" }));
      const dialog = await screen.findByRole("alertdialog");
      fireEvent.click(
        within(dialog).getByRole("button", { name: "Delete account" }),
      );
      expect(
        await screen.findByRole("heading", {
          name: "Checking deletion request",
        }),
      ).toBeVisible();
      expect(forget).not.toHaveBeenCalled();
      expect(screen.queryByText(profile.email)).not.toBeInTheDocument();

      fireEvent.click(screen.getByRole("button", { name: "Check again" }));
      expect(
        await screen.findByRole("heading", {
          name: "Your request was received",
        }),
      ).toBeVisible();
      expect(screen.getByText("Your session has ended.")).toBeVisible();
      await waitFor(() => expect(forget).toHaveBeenCalledOnce());
      expect(withdraw).toHaveBeenCalledTimes(2);
    },
  );
});
