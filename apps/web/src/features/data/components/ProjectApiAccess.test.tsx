import { createProjectService } from "@/features/projects/services/projectService";
import { createApiKeyService } from "@/features/data/services/apiKeyService";
import { AxiosError, type InternalAxiosRequestConfig } from "axios";
import {
  act,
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
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { createApiClient } from "@/shared/services/apiClients";
import { ProjectApiEndpoint } from "./ProjectApiEndpoint";
import { ProjectApiKeySection } from "./ProjectApiKeySection";
import { ProjectPageWorkspace } from "@/features/projects/components/ProjectPageWorkspace";

function ProjectApiAccessFixture({ projectId }: { projectId: string }) {
  return (
    <ProjectPageWorkspace projectId={projectId} section="API access">
      <h1>API access</h1>
      <ProjectApiEndpoint projectId={projectId} />
      <ProjectApiKeySection projectId={projectId} />
    </ProjectPageWorkspace>
  );
}

const { adapter } = vi.hoisted(() => ({ adapter: vi.fn() }));
vi.mock("@/features/projects/components/ProjectSwitcher", () => ({
  ProjectSwitcher: () => null,
}));

vi.mock("@/features/projects/model/projectServices", () => ({
  useProjectService: () => createProjectService(createApiClient({ adapter })),
}));
vi.mock("@/features/data/model/dataServices", () => ({
  useDataServices: () => ({
    keys: (projectId: string) =>
      createApiKeyService(createApiClient({ adapter }), projectId),
    origin: "",
  }),
}));
vi.mock("@/features/auth/model/useCurrentAccount", () => ({
  useCurrentAccount: () => ({ data: { name: "Alex" } }),
}));

const projectPath = "/control/v1/projects/project";
const keyPath = "/api/projects/project/keys";
const project = {
  project_id: "project",
  name: "Notices",
  purpose: "Track notices",
  status: "APPLYING",
  email_enabled: false,
  current_analysis_id: "draft",
  current_job_id: "apply",
  sources: [],
};
const secret = "test-key-that-is-not-a-real-credential";
const schema = {
  schema_version: 1,
  fields: [
    {
      field_id: "title",
      api_name: "title",
      display_name: "Title",
      type: "string",
      nullable: true,
    },
  ],
};
function response(
  config: InternalAxiosRequestConfig,
  status: number,
  data?: unknown,
) {
  return { config, status, statusText: "", headers: {}, data };
}
function reject(config: InternalAxiosRequestConfig, status: number) {
  throw new AxiosError(
    "Failure",
    "ERR_BAD_REQUEST",
    config,
    null,
    response(config, status, {
      error: {
        code: "UNAVAILABLE",
        message: "Failure",
        details: {},
        retryable: true,
      },
    }),
  );
}
function show() {
  const cache = new QueryClient({
    defaultOptions: { queries: { retry: false }, mutations: { retry: false } },
  });
  render(
    <QueryClientProvider client={cache}>
      <ProjectApiAccessFixture projectId="project" />
    </QueryClientProvider>,
  );
  return cache;
}
function setup(handler: (config: InternalAxiosRequestConfig) => unknown) {
  adapter.mockImplementation(async (config: InternalAxiosRequestConfig) => {
    if (config.url === projectPath) return response(config, 200, project);
    if (config.url === `${projectPath}/schema`)
      return response(config, 200, schema);
    return handler(config);
  });
}

async function createReportingKey() {
  const start = await screen.findByRole("button", { name: "Create key" });
  await waitFor(() => expect(start).toBeEnabled());
  fireEvent.click(start);
  const dialog = await screen.findByRole("alertdialog", {
    name: "Create API key",
  });
  fireEvent.change(within(dialog).getByLabelText("Key name"), {
    target: { value: "Reporting" },
  });
  fireEvent.click(within(dialog).getByRole("button", { name: "Create key" }));
}

describe("project API access", () => {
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
  beforeEach(() => vi.clearAllMocks());

  it("shows authentication guidance with disabled copy controls while loading the endpoint", async () => {
    const pending = Promise.withResolvers<void>();
    adapter.mockImplementation(async (config: InternalAxiosRequestConfig) => {
      if (config.url === projectPath) return response(config, 200, project);
      if (config.url === `${projectPath}/schema`) {
        await pending.promise;
        return response(config, 200, schema);
      }
      return response(config, 200, { keys: [] });
    });
    show();
    expect(
      screen.getByRole("heading", { name: "Authenticate your request" }),
    ).toBeVisible();
    expect(
      screen.getByRole("button", { name: "Copy endpoint path" }),
    ).toBeDisabled();
    expect(
      screen.getByRole("button", { name: "Copy curl example" }),
    ).toBeDisabled();
    pending.resolve();
    await waitFor(() =>
      expect(
        screen.getByRole("button", { name: "Copy endpoint path" }),
      ).toBeEnabled(),
    );
  });

  it("labels a cached endpoint as last confirmed until the active version can be checked", async () => {
    let status = 200;
    let version = 1;
    adapter.mockImplementation(async (config: InternalAxiosRequestConfig) => {
      if (config.url === projectPath) return response(config, 200, project);
      if (config.url === `${projectPath}/schema`)
        return status === 200
          ? response(config, 200, { ...schema, schema_version: version })
          : reject(config, status);
      expect(config.url).toBe(keyPath);
      return response(config, 200, { keys: [] });
    });
    const cache = show();
    const refresh = () =>
      act(() =>
        cache.refetchQueries({
          queryKey: ["projects", "project", "schema"],
          exact: true,
        }),
      );
    expect(await screen.findByText("v1 · Active")).toBeVisible();
    status = 503;
    await refresh();
    const previous = within(
      await screen.findByRole("region", { name: "Last confirmed endpoint" }),
    );
    expect(previous.getByText("v1 · Last confirmed")).toBeVisible();
    expect(
      previous.getByText("GET /api/projects/project/v1/records"),
    ).toBeVisible();
    expect(screen.queryByText("v1 · Active")).not.toBeInTheDocument();
    expect(screen.getByRole("alert")).toHaveTextContent(
      "Showing the last confirmed endpoint",
    );

    status = 200;
    version = 2;
    fireEvent.click(screen.getByRole("button", { name: "Try again" }));
    expect(await screen.findByText("v2 · Active")).toBeVisible();
    expect(screen.getByText(/Older API versions have ended/)).toBeVisible();
    expect(screen.queryByText("v1 · Last confirmed")).not.toBeInTheDocument();

    status = 403;
    await refresh();
    expect(await screen.findByRole("alert")).not.toHaveTextContent(
      "Showing the last confirmed endpoint",
    );
    expect(screen.queryByText("v2 · Active")).not.toBeInTheDocument();
    expect(screen.queryByText("v2 · Last confirmed")).not.toBeInTheDocument();
  });

  it("shows the secret once without storing it in TanStack caches and confirms revocation after 204", async () => {
    let created = false;
    let revoked = false;
    let didAttemptDelete = false;
    setup((config) => {
      if (config.url === keyPath && config.method === "post") {
        expect(JSON.parse(String(config.data))).toEqual({
          name: "Reporting service",
        });
        created = true;
        return response(config, 201, { key_id: "new", secret });
      }
      if (config.url === `${keyPath}/new` && config.method === "delete") {
        if (!didAttemptDelete) {
          didAttemptDelete = true;
          return reject(config, 503);
        }
        revoked = true;
        return response(config, 204);
      }
      expect(config.url).toBe(keyPath);
      return response(config, 200, {
        keys:
          created && !revoked
            ? [{ key_id: "new", name: "Reporting service", last_used_at: null }]
            : [],
      });
    });
    const cache = show();
    expect(await screen.findByText("v1 · Active")).toBeVisible();
    expect(
      screen.getByText(/remains available while project changes/),
    ).toBeVisible();
    fireEvent.click(screen.getByRole("button", { name: "Create key" }));
    const create = await screen.findByRole("alertdialog", {
      name: "Create API key",
    });
    fireEvent.change(within(create).getByLabelText("Key name"), {
      target: { value: " Reporting service " },
    });
    fireEvent.click(within(create).getByRole("button", { name: "Create key" }));
    const reveal = await screen.findByRole("alertdialog", {
      name: "Copy your new API key",
    });
    expect(within(reveal).getByText(secret)).toBeVisible();
    await waitFor(() =>
      expect(cache.getMutationCache().getAll()[0].state.data).toBe("new"),
    );
    expect(
      JSON.stringify(
        cache.getQueryData(["projects", "project", "api-keys"]) ?? [],
      ),
    ).not.toContain(secret);
    expect(
      JSON.stringify(
        cache
          .getMutationCache()
          .getAll()
          .map(({ state }) => state.data),
      ),
    ).not.toContain(secret);
    fireEvent.click(
      within(reveal).getByRole("button", { name: "I've saved my key" }),
    );
    expect(screen.queryByText(secret)).not.toBeInTheDocument();
    fireEvent.click(
      await screen.findByRole("button", { name: "Revoke Reporting service" }),
    );
    const revoke = await screen.findByRole("alertdialog", {
      name: "Revoke this key?",
    });
    expect(didAttemptDelete).toBe(false);
    fireEvent.click(within(revoke).getByRole("button", { name: "Revoke key" }));
    expect(await within(revoke).findByRole("alert")).toHaveTextContent(
      /could not be confirmed/,
    );
    expect(
      await screen.findByRole("rowheader", { name: "Reporting service" }),
    ).toBeInTheDocument();
    fireEvent.click(within(revoke).getByRole("button", { name: "Revoke key" }));
    expect(
      await screen.findByText("Reporting service was revoked."),
    ).toBeVisible();
    expect(
      screen.queryByRole("rowheader", { name: "Reporting service" }),
    ).not.toBeInTheDocument();
  });

  it("refreshes a lost creation response without opening a secret or repeating the request", async () => {
    let attempts = 0;
    setup((config) => {
      expect(config.url).toBe(keyPath);
      if (config.method === "post") {
        attempts += 1;
        return reject(config, 503);
      }
      return response(config, 200, {
        keys:
          attempts > 0
            ? [
                {
                  key_id: "maybe-created",
                  name: "Reporting",
                  last_used_at: null,
                },
              ]
            : [],
      });
    });
    show();
    const start = await screen.findByRole("button", { name: "Create key" });
    await waitFor(() => expect(start).toBeEnabled());
    fireEvent.click(start);
    const dialog = await screen.findByRole("alertdialog", {
      name: "Create API key",
    });
    fireEvent.change(within(dialog).getByLabelText("Key name"), {
      target: { value: "Reporting" },
    });
    const button = within(dialog).getByRole("button", { name: "Create key" });
    fireEvent.click(button);
    expect(await within(dialog).findByRole("alert")).toHaveTextContent(
      /secret is available only in the creation response/i,
    );
    expect(button).toBeDisabled();
    fireEvent.click(
      within(dialog).getByRole("button", { name: "Review key list" }),
    );
    expect(
      await screen.findByRole("rowheader", { name: "Reporting" }),
    ).toBeVisible();
    expect(
      screen.queryByRole("alertdialog", { name: "Copy your new API key" }),
    ).not.toBeInTheDocument();
    expect(attempts).toBe(1);
  });

  it("keeps the name editable after a definite validation rejection", async () => {
    const submittedNames: string[] = [];
    setup((config) => {
      expect(config.url).toBe(keyPath);
      if (config.method === "post") {
        const { name } = JSON.parse(String(config.data));
        submittedNames.push(name);
        if (name === "Rejected") return reject(config, 422);
        return response(config, 201, { key_id: "created", secret });
      }
      return response(config, 200, { keys: [] });
    });
    show();
    const start = await screen.findByRole("button", { name: "Create key" });
    await waitFor(() => expect(start).toBeEnabled());
    fireEvent.click(start);
    const dialog = await screen.findByRole("alertdialog", {
      name: "Create API key",
    });
    const name = within(dialog).getByLabelText("Key name");
    const submit = within(dialog).getByRole("button", { name: "Create key" });
    fireEvent.change(name, { target: { value: "Rejected" } });
    fireEvent.click(submit);
    expect(await within(dialog).findByRole("alert")).toHaveTextContent(
      /rejected/i,
    );
    expect(name).toHaveValue("Rejected");
    fireEvent.change(name, { target: { value: "Replacement" } });
    fireEvent.click(submit);
    expect(
      await screen.findByRole("alertdialog", { name: "Copy your new API key" }),
    ).toBeVisible();
    expect(submittedNames).toEqual(["Rejected", "Replacement"]);
  });

  it("checks the key list without a second delete when revocation status is uncertain", async () => {
    const key = { key_id: "target", name: "Reporting", last_used_at: null };
    let deletes = 0;
    let reads = 0;
    setup((config) => {
      if (config.method === "delete") {
        expect(config.url).toBe(`${keyPath}/target`);
        deletes++;
        throw new AxiosError("Connection lost", "ERR_NETWORK", config);
      }
      expect(config.url).toBe(keyPath);
      reads++;
      if (reads === 2) return reject(config, 503);
      return response(config, 200, { keys: deletes ? [] : [key] });
    });
    show();
    fireEvent.click(
      await screen.findByRole("button", { name: "Revoke Reporting" }),
    );
    const confirm = await screen.findByRole("alertdialog", {
      name: "Revoke this key?",
    });
    fireEvent.click(
      within(confirm).getByRole("button", { name: "Revoke key" }),
    );
    const check = await within(confirm).findByRole("button", {
      name: "Check key status",
    });
    expect(check).toBeEnabled();
    expect(deletes).toBe(1);
    fireEvent.click(check);
    expect(
      await screen.findByText("Reporting is no longer in the key list."),
    ).toBeVisible();
    expect(
      screen.queryByRole("rowheader", { name: "Reporting" }),
    ).not.toBeInTheDocument();
    expect(
      screen.queryByText("Reporting was revoked."),
    ).not.toBeInTheDocument();
    expect(deletes).toBe(1);
    expect(reads).toBe(3);
  });

  it.each([
    { deniedPath: projectPath, suffix: "detail", status: 403 },
    { deniedPath: keyPath, suffix: "api-keys", status: 403 },
    { deniedPath: projectPath, suffix: "detail", status: 404 },
  ])(
    "closes a secret after $deniedPath responds with $status",
    async ({ deniedPath, suffix, status }) => {
      let state = 200;
      adapter.mockImplementation(async (config: InternalAxiosRequestConfig) => {
        if (
          config.url === deniedPath &&
          config.method === "get" &&
          state !== 200
        )
          return reject(config, state);
        if (config.url === projectPath) return response(config, 200, project);
        if (config.url === `${projectPath}/schema`)
          return response(config, 200, schema);
        if (config.method === "post")
          return response(config, 201, { key_id: "created", secret });
        return response(config, 200, { keys: [] });
      });
      const cache = show();
      const refresh = () =>
        act(() =>
          cache.refetchQueries({
            queryKey: ["projects", "project", suffix],
            exact: true,
          }),
        );
      await createReportingKey();
      expect(await screen.findByText(secret)).toBeVisible();
      state = 503;
      await refresh();
      expect(screen.getByText(secret)).toBeVisible();
      state = status;
      await refresh();
      await waitFor(() => expect(screen.queryByText(secret)).toBeNull());
      expect(screen.queryByRole("alertdialog")).not.toBeInTheDocument();

      state = 200;
      await refresh();
      await waitFor(() =>
        expect(
          screen.getByRole("button", { name: "Create key" }),
        ).toBeEnabled(),
      );
      expect(screen.queryByText(secret)).not.toBeInTheDocument();
      expect(screen.queryByRole("alertdialog")).not.toBeInTheDocument();
    },
  );

  it("does not show a delayed creation response after key access is restored", async () => {
    let allowed = true;
    let posts = 0;
    let release = () => {};
    const pending = new Promise<void>((resolve) => {
      release = resolve;
    });
    setup(async (config) => {
      expect(config.url).toBe(keyPath);
      if (config.method === "post") {
        posts++;
        await pending;
        return response(config, 201, { key_id: "old-request", secret });
      }
      if (!allowed) return reject(config, 403);
      return response(config, 200, { keys: [] });
    });
    const cache = show();
    const refresh = () =>
      act(() =>
        cache.refetchQueries({
          queryKey: ["projects", "project", "api-keys"],
          exact: true,
        }),
      );
    await createReportingKey();
    await waitFor(() => expect(posts).toBe(1));
    allowed = false;
    await refresh();
    await waitFor(() => expect(screen.queryByRole("alertdialog")).toBeNull());

    allowed = true;
    await refresh();
    await act(async () => release());
    await waitFor(() => expect(cache.isMutating()).toBe(0));
    expect(screen.queryByText(secret)).not.toBeInTheDocument();
    expect(screen.queryByRole("alertdialog")).not.toBeInTheDocument();
    expect(posts).toBe(1);
  });

  it("closes revocation confirmation when project access ends", async () => {
    let allowed = true;
    const methods = new Set<string | undefined>();
    adapter.mockImplementation(async (config: InternalAxiosRequestConfig) => {
      methods.add(config.method);
      if (config.url === projectPath)
        return allowed ? response(config, 200, project) : reject(config, 403);
      if (config.url === `${projectPath}/schema`)
        return response(config, 200, schema);
      expect(config.url).toBe(keyPath);
      expect(config.method).toBe("get");
      return response(config, 200, {
        keys: [{ key_id: "target", name: "Reporting", last_used_at: null }],
      });
    });
    const cache = show();
    fireEvent.click(
      await screen.findByRole("button", { name: "Revoke Reporting" }),
    );
    expect(
      screen.getByRole("alertdialog", { name: "Revoke this key?" }),
    ).toBeVisible();
    allowed = false;
    await act(() =>
      cache.refetchQueries({
        queryKey: ["projects", "project", "detail"],
        exact: true,
      }),
    );
    expect(await screen.findByRole("alert")).toHaveTextContent(
      "We couldn’t load this project.",
    );
    expect(screen.queryByRole("alertdialog")).not.toBeInTheDocument();
    expect(screen.queryByText("Notices")).not.toBeInTheDocument();
    expect(methods).toEqual(new Set(["get"]));
  });
});
