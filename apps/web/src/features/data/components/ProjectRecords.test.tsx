import { createProjectService } from "@/features/projects/services/projectService";
import { createRecordService } from "@/features/data/services/recordService";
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
import { QueryProvider } from "@/shared/providers/QueryProvider";
import { createApiClient } from "@/shared/services/apiClients";
import { FilterDialog } from "./FilterDialog";
import { ProjectRecords } from "./ProjectRecords";
import { ProjectPageWorkspace } from "@/features/projects/components/ProjectPageWorkspace";

function ProjectDataPageFixture({ projectId }: { projectId: string }) {
  return (
    <ProjectPageWorkspace projectId={projectId} section="Data">
      <h1>Data</h1>
      <ProjectRecords projectId={projectId} />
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
    records: (projectId: string, version: number) =>
      createRecordService(createApiClient({ adapter }), projectId, version),
  }),
}));
vi.mock("@/features/auth/model/useCurrentAccount", () => ({
  useCurrentAccount: () => ({ data: { name: "Alex" } }),
}));

const project = {
  project_id: "project",
  name: "Public notices",
  purpose: "Track grants",
  status: "ACTIVE",
  email_enabled: false,
  current_analysis_id: null,
  current_job_id: null,
  sources: [],
};
const fields = [
  {
    field_id: "title",
    api_name: "title",
    display_name: "Title",
    type: "string",
    nullable: true,
    display_order: 0,
  },
  {
    field_id: "org",
    api_name: "organization",
    display_name: "Organization",
    type: "string",
    nullable: true,
    display_order: 1,
  },
];
const first = {
  record_id: 101,
  source_id: "source",
  source_url: null,
  title: null,
  organization: "",
};
const second = {
  record_id: 303,
  source_id: "source",
  source_url: "https://example.test/item/303",
  collected_at: "2026-11-07T00:20:00Z",
  title: "Replacement",
  organization: "City",
};
const projectPath = "/control/v1/projects/project";
const dataPath = "/api/projects/project";

function response(
  config: InternalAxiosRequestConfig,
  status: number,
  data: unknown,
) {
  return { config, status, statusText: "", headers: {}, data };
}
function reject(
  config: InternalAxiosRequestConfig,
  status: number,
  code: string,
  retryable = status >= 500,
) {
  throw new AxiosError(
    code,
    "ERR_BAD_REQUEST",
    config,
    null,
    response(config, status, {
      error: { code, message: code, details: {}, retryable },
    }),
  );
}
function page(
  config: InternalAxiosRequestConfig,
  data: unknown[],
  cursor: string | null,
  version = 1,
  revision = cursor ? 1 : 2,
) {
  return response(config, 200, {
    data,
    meta: {
      schema_version: version,
      dataset_revision: revision,
      returned_count: data.length,
      has_more: cursor !== null,
      next_cursor: cursor,
    },
  });
}
function show() {
  render(
    <QueryProvider>
      <ProjectDataPageFixture projectId="project" />
    </QueryProvider>,
  );
}
function setup(
  handler: (config: InternalAxiosRequestConfig) => unknown,
  version = () => 1,
) {
  adapter.mockImplementation(async (config: InternalAxiosRequestConfig) => {
    if (config.url === projectPath) return response(config, 200, project);
    if (config.url === `${projectPath}/schema`)
      return response(config, 200, { schema_version: version(), fields });
    return handler(config);
  });
}

async function findEnabledFilterButton() {
  return waitFor(() => {
    const button = screen.getByRole("button", { name: "Add filter" });
    expect(button).toBeEnabled();
    return button;
  });
}

describe("published records", () => {
  beforeAll(() => {
    Object.defineProperty(HTMLElement.prototype, "scrollIntoView", {
      configurable: true,
      value: vi.fn(),
    });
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
    Reflect.deleteProperty(HTMLElement.prototype, "scrollIntoView");
    Reflect.deleteProperty(HTMLDialogElement.prototype, "showModal");
    Reflect.deleteProperty(HTMLDialogElement.prototype, "close");
  });
  beforeEach(() => vi.clearAllMocks());

  it("keeps filter controls visible and inactive until the schema is confirmed", async () => {
    const pending = Promise.withResolvers<void>();
    adapter.mockImplementation(async (config: InternalAxiosRequestConfig) => {
      if (config.url === projectPath) return response(config, 200, project);
      if (config.url === `${projectPath}/schema`) {
        await pending.promise;
        return response(config, 200, { schema_version: 1, fields });
      }
      return page(config, [first], null);
    });
    show();
    expect(screen.getByRole("button", { name: "Add filter" })).toBeDisabled();
    expect(screen.getByRole("button", { name: "Fields" })).toBeDisabled();
    pending.resolve();
    expect(await findEnabledFilterButton()).toBeVisible();
  });

  it("prefills HTTPS on blur and submits a bare address without a blur", () => {
    const onAdd = vi.fn();
    render(
      <FilterDialog
        fields={[
          {
            fieldId: "link",
            apiName: "link",
            displayName: "Link",
            type: "url",
          },
        ]}
        filters={[]}
        close={vi.fn()}
        onAdd={onAdd}
      />,
    );
    const value = screen.getByLabelText("Value");
    fireEvent.change(value, { target: { value: "example.test/notices" } });
    fireEvent.blur(value);
    expect(value).toHaveValue("https://example.test/notices");
    fireEvent.change(value, { target: { value: "example.test/notices?v=1" } });
    fireEvent.click(screen.getByRole("button", { name: "Apply filter" }));
    expect(onAdd).toHaveBeenCalledExactlyOnceWith({
      field: "link",
      operator: "eq",
      value: "https://example.test/notices?v=1",
    });
  });

  it("retires a rejected cursor and confirms the restart only after the first page loads", async () => {
    const cursors: string[] = [];
    setup((config) => {
      if (config.url === `${dataPath}/v1/records/303`)
        return response(config, 200, { data: second });
      expect(config.url).toBe(`${dataPath}/v1/records`);
      const params = config.params as URLSearchParams;
      cursors.push(params.get("cursor") ?? "first");
      expect(params.get("sort_by")).toBe("record_id");
      if (params.has("cursor")) return reject(config, 409, "DATASET_CHANGED");
      if (cursors.length === 3) return reject(config, 503, "DATA_UNAVAILABLE");
      return cursors.length === 1
        ? page(config, [first], "opaque+key/=")
        : page(config, [second], null);
    });
    const client = new QueryClient({
      defaultOptions: { queries: { retry: false } },
    });
    render(
      <QueryClientProvider client={client}>
        <ProjectDataPageFixture projectId="project" />
      </QueryClientProvider>,
    );
    const table = await screen.findByRole("table");
    expect(
      within(table).getByRole("columnheader", { name: "Title" }),
    ).toBeVisible();
    expect(await within(table).findByText("null")).toBeVisible();
    expect(within(table).getByText('""')).toBeVisible();
    fireEvent.click(screen.getByRole("button", { name: "Next results" }));
    expect(await screen.findByRole("alert")).toHaveTextContent(
      "We couldn’t load records.",
    );
    expect(
      screen.queryByText(/Results restarted from the first page/),
    ).not.toBeInTheDocument();
    fireEvent.click(screen.getByRole("button", { name: "Try again" }));
    expect(
      await screen.findByText(/Results restarted from the first page/),
    ).toBeVisible();
    await act(() =>
      client.refetchQueries({
        queryKey: ["projects", "project", "records", 1],
        type: "active",
      }),
    );
    const row = await screen.findByRole("row", { name: /Replacement/ });
    expect(
      within(row).getByRole("cell", { name: "Replacement" }),
    ).toBeVisible();
    expect(
      within(row).getByRole("cell", { name: second.source_url }),
    ).toBeVisible();
    expect(
      within(row).getByRole("cell", { name: /Nov 7, 2026/ }),
    ).toBeVisible();
    expect(within(row).getAllByRole("button")).toHaveLength(1);
    fireEvent.click(
      within(row).getByRole("button", { name: /^View record 303:/ }),
    );
    const drawer = await screen.findByRole("dialog", {
      name: "Record details",
    });
    expect(
      await within(drawer).findByRole("link", { name: second.source_url }),
    ).toHaveAttribute("href", second.source_url);
    expect(cursors).toEqual([
      "first",
      "opaque+key/=",
      "first",
      "first",
      "first",
    ]);
  });

  it("applies a field filter from the first page and distinguishes no matches from no data", async () => {
    setup((config) => {
      const params = config.params as URLSearchParams;
      if (!params.has("filter[title][eq]"))
        return page(config, [first], "opaque");
      expect(params.get("filter[title][eq]")).toBe("No matches");
      expect(params.has("cursor")).toBe(false);
      return page(config, [], null);
    });
    show();
    fireEvent.click(await findEnabledFilterButton());
    const dialog = await screen.findByRole("dialog", { name: "Add filter" });
    fireEvent.change(within(dialog).getByLabelText("Value"), {
      target: { value: "No matches" },
    });
    fireEvent.click(
      within(dialog).getByRole("button", { name: "Apply filter" }),
    );
    expect(
      await screen.findByRole("heading", { name: "No matching records" }),
    ).toBeVisible();
    const appliedFilter = screen.getByRole("button", {
      name: "Remove filter for Title, Equals",
      description: "No matches",
    });
    expect(appliedFilter).toHaveTextContent("Title · Equals · No matches");
    fireEvent.click(appliedFilter);
    expect(
      await screen.findByRole("button", { name: /^View record 101:/ }),
    ).toBeVisible();
  });

  it("filters by the public source ID and retains other conditions", async () => {
    const sourceId = "1c226765-48b1-4518-ad16-057e8998eb84";
    const record = { ...second, source_id: sourceId, title: "Notice" };
    const earlier = {
      ...first,
      source_id: "ccfb6e54-21d8-4cb4-84eb-07af72d53917",
      title: "Notice",
    };
    const scoped = vi.fn();
    setup((config) => {
      if (config.url === `${dataPath}/v1/records/303`)
        return response(config, 200, { data: record });
      expect(config.url).toBe(`${dataPath}/v1/records`);
      const params = config.params as URLSearchParams;
      if (params.has("filter[source_id][eq]")) {
        scoped(Object.fromEntries(params));
        return page(config, [record], null);
      }
      if (params.get("cursor") === "title-next")
        return page(config, [record], null);
      return page(config, [earlier], "title-next");
    });
    show();
    fireEvent.click(await findEnabledFilterButton());
    const filter = within(
      await screen.findByRole("dialog", { name: "Add filter" }),
    );
    fireEvent.change(filter.getByLabelText("Value"), {
      target: { value: "Notice" },
    });
    fireEvent.click(filter.getByRole("button", { name: "Apply filter" }));
    fireEvent.click(
      await screen.findByRole("button", { name: "Next results" }),
    );
    fireEvent.click(
      await screen.findByRole("button", { name: /^View record 303:/ }),
    );
    const drawer = within(
      await screen.findByRole("dialog", { name: "Record details" }),
    );
    expect(drawer.queryByText(sourceId)).not.toBeInTheDocument();
    fireEvent.click(drawer.getByRole("button", { name: "Close" }));
    fireEvent.click(screen.getByRole("button", { name: "Add filter" }));
    const sourceFilter = within(
      await screen.findByRole("dialog", { name: "Add filter" }),
    );
    fireEvent.keyDown(sourceFilter.getByLabelText("Field"), { key: "Enter" });
    fireEvent.click(await screen.findByRole("option", { name: "Source ID" }));
    fireEvent.change(sourceFilter.getByLabelText("Value"), {
      target: { value: sourceId },
    });
    fireEvent.click(sourceFilter.getByRole("button", { name: "Apply filter" }));
    expect(
      await screen.findByRole("button", {
        name: "Remove filter for Source ID, Equals",
      }),
    ).toBeVisible();
    expect(
      screen.getByRole("button", { name: "Remove filter for Title, Equals" }),
    ).toBeVisible();
    expect(screen.queryByRole("dialog")).not.toBeInTheDocument();
    await waitFor(() =>
      expect(scoped).toHaveBeenCalledExactlyOnceWith({
        sort_by: "record_id",
        sort_order: "asc",
        "filter[title][eq]": "Notice",
        "filter[source_id][eq]": sourceId,
      }),
    );
  });

  it("preserves the current records and open detail during a schema refresh failure and hides them on access denial", async () => {
    let schemaStatus = 200;
    let projectStatus = 200;
    const queries: string[] = [];
    adapter.mockImplementation(async (config: InternalAxiosRequestConfig) => {
      if (config.url === projectPath) {
        if (projectStatus !== 200)
          return reject(config, projectStatus, "PROJECT_UNAVAILABLE");
        return response(config, 200, project);
      }
      if (config.url === `${projectPath}/schema`) {
        if (schemaStatus !== 200)
          return reject(config, schemaStatus, "SCHEMA_UNAVAILABLE", false);
        return response(config, 200, { schema_version: 1, fields });
      }
      if (config.url === `${dataPath}/v1/records/303`)
        return response(config, 200, { data: second });
      expect(config.url).toBe(`${dataPath}/v1/records`);
      const params = config.params as URLSearchParams;
      queries.push(params.toString());
      const selectedTitle = params.get("filter[title][eq]");
      if (params.has("cursor"))
        return page(config, [{ ...second, title: selectedTitle }], null);
      return page(
        config,
        [{ ...first, title: selectedTitle }],
        "same-criteria",
      );
    });
    const client = new QueryClient({
      defaultOptions: { queries: { retry: false } },
    });
    render(
      <QueryClientProvider client={client}>
        <ProjectDataPageFixture projectId="project" />
      </QueryClientProvider>,
    );
    fireEvent.click(await findEnabledFilterButton());
    const filter = within(
      await screen.findByRole("dialog", { name: "Add filter" }),
    );
    fireEvent.change(filter.getByLabelText("Value"), {
      target: { value: "Notice" },
    });
    fireEvent.click(filter.getByRole("button", { name: "Apply filter" }));
    fireEvent.click(
      await screen.findByRole("button", { name: "Next results" }),
    );
    expect(
      await screen.findByRole("button", { name: /^View record 303:/ }),
    ).toBeVisible();
    fireEvent.click(screen.getByRole("button", { name: /^View record 303:/ }));
    const drawer = within(
      await screen.findByRole("dialog", { name: "Record details" }),
    );
    expect(await drawer.findByText("Replacement")).toBeVisible();
    const refreshSchema = () =>
      act(() =>
        client.refetchQueries({
          queryKey: ["projects", "project", "schema"],
          exact: true,
        }),
      );

    schemaStatus = 503;
    await refreshSchema();
    expect(await drawer.findByRole("alert")).toHaveTextContent(
      "Showing the last confirmed data view",
    );
    expect(
      screen.getByRole("button", { name: "Remove filter for Title, Equals" }),
    ).toBeVisible();
    expect(
      screen.getByRole("button", { name: /^View record 303:/ }),
    ).toBeVisible();
    const beforeRetry = [...queries];
    schemaStatus = 200;
    fireEvent.click(drawer.getByRole("button", { name: "Try again" }));
    await waitFor(() =>
      expect(screen.queryByRole("alert")).not.toBeInTheDocument(),
    );
    expect(
      screen.getByRole("button", { name: /^View record 303:/ }),
    ).toBeVisible();
    expect(queries).toEqual(beforeRetry);
    expect(drawer.getByText("Replacement")).toBeVisible();
    fireEvent.click(drawer.getByRole("button", { name: "Close" }));

    projectStatus = 503;
    await act(() =>
      client.refetchQueries({
        queryKey: ["projects", "project", "detail"],
        exact: true,
      }),
    );
    expect(await screen.findByRole("alert")).toHaveTextContent(
      "Showing the last confirmed data view",
    );
    expect(
      screen.getByRole("button", { name: /^View record 303:/ }),
    ).toBeVisible();
    projectStatus = 200;
    fireEvent.click(screen.getByRole("button", { name: "Try again" }));
    await waitFor(() =>
      expect(screen.queryByRole("alert")).not.toBeInTheDocument(),
    );
    expect(queries).toEqual(beforeRetry);

    schemaStatus = 403;
    await refreshSchema();
    expect(await screen.findByRole("alert")).toHaveTextContent(
      "We couldn’t load",
    );
    expect(screen.queryByRole("table")).not.toBeInTheDocument();
  });

  it("uses the confirmed current schema when a list API version retires", async () => {
    let retired = false;
    setup(
      (config) => {
        if (config.url === `${dataPath}/v1/records`) {
          retired = true;
          return reject(config, 410, "SCHEMA_VERSION_GONE");
        }
        expect(config.url).toBe(`${dataPath}/v2/records`);
        return page(config, [second], null, 2);
      },
      () => (retired ? 2 : 1),
    );
    show();
    await waitFor(() =>
      expect(
        screen.getByRole("button", { name: /^View record 303:/ }),
      ).toBeVisible(),
    );
  });

  it("rechecks an open record when Data reports a newer dataset revision before Control changes", async () => {
    let revision = 1;
    const detailRevisions: number[] = [];
    setup((config) => {
      if (config.url === `${dataPath}/v1/records/303`) {
        detailRevisions.push(revision);
        return revision === 1
          ? response(config, 200, { data: second })
          : reject(config, 404, "RECORD_NOT_FOUND");
      }
      expect(config.url).toBe(`${dataPath}/v1/records`);
      return page(
        config,
        revision === 1 ? [second] : [first],
        null,
        1,
        revision,
      );
    });
    const client = new QueryClient({
      defaultOptions: { queries: { retry: false } },
    });
    render(
      <QueryClientProvider client={client}>
        <ProjectDataPageFixture projectId="project" />
      </QueryClientProvider>,
    );
    fireEvent.click(
      await screen.findByRole("button", { name: /^View record 303:/ }),
    );
    const drawer = within(
      await screen.findByRole("dialog", { name: "Record details" }),
    );
    expect(
      await drawer.findByRole("link", { name: second.source_url }),
    ).toBeVisible();

    revision = 2;
    await act(() =>
      client.refetchQueries({
        queryKey: ["projects", "project", "records", 1],
        type: "active",
        predicate: ({ queryKey }) => queryKey[4] !== "detail",
      }),
    );
    expect(await drawer.findByRole("alert")).toHaveTextContent(
      "This record is no longer available.",
    );
    expect(
      drawer.queryByRole("link", { name: second.source_url }),
    ).not.toBeInTheDocument();
    expect(detailRevisions).toEqual([1, 2]);
    fireEvent.click(drawer.getByRole("button", { name: "Close" }));
    expect(
      await screen.findByRole("button", { name: /^View record 101:/ }),
    ).toBeVisible();
    expect(
      screen.queryByRole("button", { name: /^View record 303:/ }),
    ).not.toBeInTheDocument();
  });

  it("keeps applied filters while recovering from list failure and closes cached details on denial", async () => {
    let listStatus = 200;
    const filters: Array<string | null> = [];
    setup((config) => {
      if (config.url === `${dataPath}/v1/records/303`)
        return response(config, 200, { data: second });
      expect(config.url).toBe(`${dataPath}/v1/records`);
      filters.push((config.params as URLSearchParams).get("filter[title][eq]"));
      return listStatus === 200
        ? page(config, [second], null)
        : reject(config, listStatus, "RECORDS_UNAVAILABLE");
    });
    const client = new QueryClient({
      defaultOptions: { queries: { retry: false } },
    });
    render(
      <QueryClientProvider client={client}>
        <ProjectDataPageFixture projectId="project" />
      </QueryClientProvider>,
    );
    const refreshList = () =>
      act(() =>
        client.refetchQueries({
          queryKey: ["projects", "project", "records", 1],
          type: "active",
          predicate: ({ queryKey }) => queryKey[4] !== "detail",
        }),
      );
    fireEvent.click(await findEnabledFilterButton());
    const filter = within(
      await screen.findByRole("dialog", { name: "Add filter" }),
    );
    fireEvent.change(filter.getByLabelText("Value"), {
      target: { value: "Replacement" },
    });
    fireEvent.click(filter.getByRole("button", { name: "Apply filter" }));
    fireEvent.click(
      await screen.findByRole("button", { name: /^View record 303:/ }),
    );
    const drawer = within(
      await screen.findByRole("dialog", { name: "Record details" }),
    );
    expect(
      await drawer.findByRole("link", { name: second.source_url }),
    ).toBeVisible();
    listStatus = 503;
    await refreshList();
    expect(await drawer.findByRole("alert")).toHaveTextContent(
      "We couldn’t load records.",
    );
    expect(drawer.getByRole("link", { name: second.source_url })).toBeVisible();

    listStatus = 403;
    await refreshList();
    await waitFor(() =>
      expect(screen.queryByRole("dialog")).not.toBeInTheDocument(),
    );
    expect(
      await screen.findByText(
        "You don’t have permission to view these records.",
      ),
    ).toBeVisible();
    expect(
      screen.queryByRole("link", { name: second.source_url }),
    ).not.toBeInTheDocument();
    expect(
      screen.queryByRole("button", { name: /^View record 303:/ }),
    ).not.toBeInTheDocument();
    listStatus = 200;
    fireEvent.click(screen.getByRole("button", { name: "Try again" }));
    expect(
      await screen.findByRole("button", { name: /^View record 303:/ }),
    ).toBeVisible();
    expect(
      screen.getByRole("button", { name: "Remove filter for Title, Equals" }),
    ).toBeVisible();
    expect(screen.queryByRole("dialog")).not.toBeInTheDocument();
    expect(filters.at(-1)).toBe("Replacement");
  });

  it("refreshes the open dataset when the current collection finishes on the same API version", async () => {
    let finished = false;
    adapter.mockImplementation(async (config: InternalAxiosRequestConfig) => {
      if (config.url === projectPath)
        return response(config, 200, {
          ...project,
          current_job_id: "collection",
        });
      if (config.url === `${projectPath}/schema`)
        return response(config, 200, { schema_version: 1, fields });
      expect(config.url).toBe(`${dataPath}/v1/records`);
      return page(config, [finished ? second : first], null);
    });
    const client = new QueryClient();
    render(
      <QueryClientProvider client={client}>
        <ProjectDataPageFixture projectId="project" />
      </QueryClientProvider>,
    );
    await screen.findByRole("button", { name: /^View record 101:/ });
    finished = true;
    await act(async () => {
      client.setQueryData(["projects", "project", "detail"], (old: object) => ({
        ...old,
        currentJobId: null,
      }));
    });
    expect(
      await screen.findByRole("button", { name: /^View record 303:/ }),
    ).toBeVisible();
    expect(
      screen.queryByRole("button", { name: /^View record 101:/ }),
    ).not.toBeInTheDocument();
  });

  it.each(["last success", "connected source removal"])(
    "refreshes filtered records when %s changes without a visible job",
    async (change) => {
      const initialSuccess = "2026-11-24T00:00:00Z";
      const initialSource = {
        project_source_id: "source",
        list_url: "https://example.test/list",
        status: "ACTIVE",
        last_success_at: initialSuccess,
        next_scheduled_at: null,
        duration_ms: null,
        list_item_count: null,
        normal_extracted_record_count: null,
      };
      const remainingSource = {
        ...initialSource,
        project_source_id: "remaining-source",
        list_url: "https://example.test/remaining",
      };
      let changed = false;
      const queries: [string | null, string | null][] = [];
      adapter.mockImplementation(async (config: InternalAxiosRequestConfig) => {
        if (config.url === projectPath)
          return response(config, 200, {
            ...project,
            sources:
              changed && change === "connected source removal"
                ? [remainingSource]
                : [
                    {
                      ...initialSource,
                      last_success_at: changed
                        ? "2026-11-24T12:00:00Z"
                        : initialSuccess,
                    },
                    remainingSource,
                  ],
          });
        if (config.url === `${projectPath}/schema`)
          return response(config, 200, { schema_version: 1, fields });
        expect(config.url).toBe(`${dataPath}/v1/records`);
        const params = config.params as URLSearchParams;
        const filter = params.get("filter[title][eq]");
        const cursor = params.get("cursor");
        queries.push([filter, cursor]);
        if (changed && cursor) return reject(config, 409, "DATASET_CHANGED");
        if (cursor) return page(config, [{ ...second, title: filter }], null);
        return page(
          config,
          changed
            ? [
                {
                  ...first,
                  record_id: 808,
                  source_id: "remaining-source",
                  title: filter,
                },
              ]
            : [{ ...first, title: filter }],
          changed ? null : "earlier-page",
        );
      });
      const client = new QueryClient({
        defaultOptions: { queries: { retry: false } },
      });
      render(
        <QueryClientProvider client={client}>
          <ProjectDataPageFixture projectId="project" />
        </QueryClientProvider>,
      );
      fireEvent.click(await findEnabledFilterButton());
      const filter = within(
        await screen.findByRole("dialog", { name: "Add filter" }),
      );
      fireEvent.change(filter.getByLabelText("Value"), {
        target: { value: "grants" },
      });
      fireEvent.click(filter.getByRole("button", { name: "Apply filter" }));
      fireEvent.click(
        await screen.findByRole("button", { name: "Next results" }),
      );
      expect(
        await screen.findByRole("button", { name: /^View record 303:/ }),
      ).toBeVisible();

      changed = true;
      await act(() =>
        client.refetchQueries({
          queryKey: ["projects", "project", "detail"],
          exact: true,
        }),
      );
      expect(
        await screen.findByRole("button", { name: /^View record 808:/ }),
      ).toBeVisible();
      expect(
        screen.getByText(
          "The dataset changed. Results restarted from the first page.",
        ),
      ).toBeVisible();
      expect(queries).toEqual([
        [null, null],
        ["grants", null],
        ["grants", "earlier-page"],
        ["grants", "earlier-page"],
        ["grants", null],
      ]);
    },
  );
});
