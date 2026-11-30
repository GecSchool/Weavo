import { analysisKeys } from "../model/analysisQueries";
import { createQueryClient } from "@/shared/model/createQueryClient";
import { loadPublishedSamples } from "@/features/data/services/publishedSamples";
import { createProjectService } from "@/features/projects/services/projectService";
import { createAnalysisService } from "@/features/analysis/services/analysisService";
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
import type { AnalysisSnapshot } from "../types/analysis";
import { QueryProvider } from "@/shared/providers/QueryProvider";
import { createApiClient } from "@/shared/services/apiClients";
import { AnalysisReview } from "./AnalysisReview";
import type { AnalysisReviewProps } from "../model/useAnalysisReviewFlow";

async function advanceToReviewStep(stepNumber: number) {
  const current = await screen.findByRole("button", { current: "step" });
  const steps = within(
    screen.getByRole("navigation", { name: "Review steps" }),
  );
  const currentNumber = steps.getAllByRole("button").indexOf(current) + 1;
  for (let number = currentNumber; number < stepNumber; number += 1) {
    fireEvent.click(screen.getByRole("button", { name: /^Next · / }));
  }
}

function AnalysisReviewFixture(props: AnalysisReviewProps) {
  return <AnalysisReview {...props} />;
}

const { adapter } = vi.hoisted(() => ({ adapter: vi.fn() }));
vi.mock("@/features/projects/model/projectServices", () => ({
  useProjectService: () => createProjectService(createApiClient({ adapter })),
}));
vi.mock("@/features/analysis/model/analysisServices", () => ({
  useAnalysisServices: () => ({
    draft: (projectId: string, analysisId: string) =>
      createAnalysisService(
        createApiClient({ adapter }),
        projectId,
        analysisId,
      ),
    publishedSamples: (
      projectId: string,
      version: number,
      signal?: AbortSignal,
    ) =>
      loadPublishedSamples(
        createApiClient({ adapter }),
        projectId,
        version,
        signal,
      ),
  }),
}));
vi.mock("@/features/auth/model/useCurrentAccount", () => ({
  useCurrentAccount: () => ({ data: { userId: "user", name: "Alex" } }),
}));

function response(
  config: InternalAxiosRequestConfig,
  status: number,
  data: unknown,
) {
  return { config, status, statusText: "", headers: {}, data };
}

const initialField = {
  field_id: "title",
  api_name: "title",
  display_name: "Title",
  description: null,
  display_order: 0,
  type: "string",
  nullable: true,
};
const source = {
  project_source_id: "source",
  list_url: "https://example.test/list",
  status: "PENDING",
  last_success_at: null,
  next_scheduled_at: null,
  duration_ms: null,
  list_item_count: null,
  normal_extracted_record_count: null,
};
const draftRule = {
  project_source_id: "source",
  connector_revision: 1,
  navigation: {
    list_url: source.list_url,
    initial_actions: [],
    list_access: { method: "BROWSER", wait_selector: ".list-row" },
    item_selector: ".list-row",
    pagination: { type: "SCROLL", scroll_container_selector: null },
  },
  field_connectors: [
    {
      field_id: "title",
      location: "LIST",
      selector: ".title",
      extract: { type: "TEXT", attribute: null },
    },
  ],
};

function successfulDraft(revision: number) {
  return {
    analysis_id: "draft",
    status: "READY",
    candidate_revision: revision,
    validation_status: "PASSED",
    candidate: {
      fields: [initialField],
      source_rules: [draftRule],
      excluded_project_source_ids: [],
    },
    sources: [
      {
        project_source_id: "source",
        status: "SUCCEEDED",
        validation_revision: revision,
        sample_revision: 1,
        samples: [],
        error: null,
      },
      {
        project_source_id: "failed-source",
        status: "FAILED",
        validation_revision: null,
        sample_revision: null,
        samples: [],
        error: { code: "SOURCE_UNAVAILABLE" },
      },
    ],
  };
}

describe("analysis review", () => {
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

  beforeEach(() => window.sessionStorage.clear());

  it("confirms unsaved changes before dismissing the common field drawer", async () => {
    adapter.mockImplementation(async (config: InternalAxiosRequestConfig) => {
      if (config.url?.endsWith("/analyses/draft")) {
        return response(config, 200, successfulDraft(1));
      }
      if (config.url?.endsWith("/schema")) {
        return response(config, 200, { schema_version: null, fields: [] });
      }
      return response(config, 200, {
        project_id: "project",
        name: "Notices",
        purpose: "Collect notices",
        status: "AWAITING_APPROVAL",
        email_enabled: false,
        current_analysis_id: "draft",
        current_job_id: null,
        sources: [source],
      });
    });
    render(
      <QueryProvider>
        <AnalysisReviewFixture projectId="project" analysisId="draft" />
      </QueryProvider>,
    );
    await advanceToReviewStep(2);

    const table = screen.getByRole("table");
    const edit = within(table).getByRole("button", { name: "Edit Title" });
    edit.focus();
    fireEvent.click(edit);
    const drawer = screen.getByRole("dialog", { name: "Edit common field" });
    expect(drawer).toHaveAttribute("data-placement", "drawer");
    expect(drawer).toHaveClass(
      "w-record-drawer",
      "rounded-none",
      "inset-y-0",
      "h-dvh",
    );
    expect(drawer).not.toHaveClass("md:top-workspace-header");
    expect(screen.getByRole("table")).toBe(table);
    expect(edit).toHaveAttribute("aria-current", "true");

    const input = within(drawer).getByLabelText("Display name");
    fireEvent.change(input, { target: { value: "Unsaved title" } });
    const bounds = vi
      .spyOn(drawer, "getBoundingClientRect")
      .mockReturnValue(new DOMRect(600, 72, 400, 700));
    fireEvent(
      drawer,
      new MouseEvent("pointerdown", {
        bubbles: true,
        button: 0,
        clientX: 50,
        clientY: 100,
      }),
    );
    fireEvent.click(drawer, { clientX: 50, clientY: 100 });

    const confirmation = () =>
      within(
        screen.getByRole("alertdialog", { name: "Discard unsaved edits?" }),
      );
    fireEvent.click(
      confirmation().getByRole("button", { name: "Keep editing" }),
    );
    expect(input).toHaveValue("Unsaved title");
    expect(drawer).toBeVisible();

    fireEvent(drawer, new Event("cancel", { cancelable: true }));
    fireEvent.click(
      confirmation().getByRole("button", { name: "Discard edits" }),
    );
    expect(drawer).not.toBeInTheDocument();
    expect(edit).not.toHaveAttribute("aria-current");
    await waitFor(() => expect(edit).toHaveFocus());
    bounds.mockRestore();

    fireEvent.click(edit);
    expect(screen.getByLabelText("Display name")).toHaveValue("Title");
    const reopenedEditor = within(
      screen.getByRole("dialog", { name: "Edit common field" }),
    );
    expect(
      reopenedEditor.getByRole("button", { name: "Remove from draft" }),
    ).toHaveClass("text-muted-foreground");
    fireEvent.click(reopenedEditor.getByRole("button", { name: "Cancel" }));

    const addCommonField = screen.getByRole("button", { name: "Add field" });
    expect(addCommonField).toHaveTextContent("+ Add field");
    expect(table).not.toContainElement(addCommonField);
    expect(
      table.compareDocumentPosition(addCommonField) &
        Node.DOCUMENT_POSITION_FOLLOWING,
    ).toBeTruthy();
    fireEvent.click(addCommonField);
    const addDrawer = screen.getByRole("dialog", { name: "Add common field" });
    const addForm = within(addDrawer);
    expect(addDrawer).toHaveAttribute("data-placement", "drawer");
    expect(addDrawer).toHaveClass("w-record-drawer", "inset-y-0", "h-dvh");
    expect(addForm.getByLabelText("Display name")).toHaveValue("");
    expect(
      addForm.queryByRole("button", { name: "Remove from draft" }),
    ).not.toBeInTheDocument();
    expect(addForm.getByRole("button", { name: "Save draft" })).toBeVisible();
    expect(edit).not.toHaveAttribute("aria-current");

    fireEvent.change(addForm.getByLabelText("Display name"), {
      target: { value: "New field" },
    });
    fireEvent.click(addForm.getByRole("button", { name: "Cancel" }));
    fireEvent.click(
      confirmation().getByRole("button", { name: "Discard edits" }),
    );
    expect(addDrawer).not.toBeInTheDocument();
    expect(screen.getByRole("table")).toBe(table);

    await advanceToReviewStep(3);
    const matrix = screen.getByRole("region", { name: "Sources and fields" });
    const addFieldColumn = within(matrix).getAllByRole("columnheader").at(-1)!;
    const addField = within(addFieldColumn).getByRole("button", {
      name: "Add field",
    });
    expect(addField).toHaveTextContent("+ Add field");
    fireEvent.click(addField);
    expect(
      screen.getByRole("dialog", { name: "Add common field" }),
    ).toHaveAttribute("data-placement", "drawer");
  });

  it("posts an initial review source with the current revision and refreshes the list", async () => {
    const submit = vi.fn();
    let added = false;
    const newUrl = "https://example.test/funding";
    const extra = { ...source, project_source_id: "funding", list_url: newUrl };
    adapter.mockImplementation(async (config: InternalAxiosRequestConfig) => {
      const path = config.url ?? "";
      if (config.method === "post" && path.endsWith("/sources")) {
        submit(JSON.parse(String(config.data)));
        added = true;
        return response(config, 201, {
          analysis_id: "draft",
          project_source_id: "funding",
          candidate_revision: 2,
          job_id: "funding-retry",
        });
      }
      if (path.endsWith("/jobs/funding-retry"))
        return response(config, 200, {
          job_id: "funding-retry",
          status: "SUCCEEDED",
        });
      if (path.endsWith("/schema"))
        throw new AxiosError(
          "Schema unavailable",
          undefined,
          config,
          undefined,
          await response(config, 404, { code: "SCHEMA_NOT_FOUND" }),
        );
      if (path.endsWith("/analyses/draft")) {
        const draft = successfulDraft(added ? 2 : 1);
        if (added) {
          draft.sources.push({
            ...draft.sources[0],
            project_source_id: "funding",
          });
          draft.candidate.source_rules.push({
            ...draftRule,
            project_source_id: "funding",
            navigation: { ...draftRule.navigation, list_url: newUrl },
          });
        }
        return response(config, 200, { ...draft, mode: "initial" });
      }
      return response(config, 200, {
        project_id: "project",
        name: "Notices",
        purpose: "Collect notices",
        status: "AWAITING_APPROVAL",
        email_enabled: false,
        current_analysis_id: "draft",
        current_job_id: null,
        sources: added ? [source, extra] : [source],
      });
    });

    render(
      <QueryProvider>
        <AnalysisReviewFixture projectId="project" analysisId="draft" />
      </QueryProvider>,
    );
    fireEvent.click(
      await screen.findByRole("button", { name: "+ Add source" }),
    );
    const field = screen.getByRole("textbox", { name: "Public list page URL" });
    await waitFor(() => expect(field).toHaveFocus());
    fireEvent.change(field, { target: { value: "example.test/funding" } });
    fireEvent.click(screen.getByRole("button", { name: "Add to draft" }));
    await waitFor(() =>
      expect(submit).toHaveBeenCalledExactlyOnceWith({
        analysis_id: "draft",
        expected_revision: 1,
        list_url: newUrl,
      }),
    );
    expect(await screen.findByRole("link", { name: newUrl })).toBeVisible();
  });

  it("adds a source from Collection rules using the Sources inline form and current revision", async () => {
    const submitted = vi.fn();
    const newUrl = "https://example.test/new-source";
    const newSource = {
      ...source,
      project_source_id: "new-source",
      list_url: newUrl,
    };
    let added = false;
    let ruleReady = false;
    const analysisFinished = Promise.withResolvers<void>();
    const draft = successfulDraft(1);
    const fields = [{ ...initialField, display_name: "Edited title" }];
    adapter.mockImplementation(async (config: InternalAxiosRequestConfig) => {
      if (config.method === "post" && config.url?.endsWith("/sources")) {
        submitted(JSON.parse(String(config.data)));
        added = true;
        return response(config, 201, {
          analysis_id: "draft",
          project_source_id: "new-source",
          candidate_revision: 2,
          job_id: "new-source-job",
        });
      }
      if (config.url?.includes("/jobs/")) {
        await analysisFinished.promise;
        ruleReady = true;
        return response(config, 200, {
          job_id: "new-source-job",
          status: "SUCCEEDED",
        });
      }
      if (config.url?.endsWith("/analyses/draft")) {
        const processed = {
          ...draft.sources[0],
          validation_revision: added ? 2 : 1,
        };
        return response(config, 200, {
          ...draft,
          candidate_revision: added ? 2 : 1,
          candidate: {
            ...draft.candidate,
            fields,
            source_rules: ruleReady
              ? [
                  ...draft.candidate.source_rules,
                  {
                    ...draftRule,
                    project_source_id: "new-source",
                    navigation: { ...draftRule.navigation, list_url: newUrl },
                  },
                ]
              : draft.candidate.source_rules,
          },
          sources: added
            ? [processed, { ...processed, project_source_id: "new-source" }]
            : [processed],
        });
      }
      if (config.url?.endsWith("/schema")) {
        throw new AxiosError(
          "Schema unavailable",
          undefined,
          config,
          undefined,
          await response(config, 404, { code: "SCHEMA_NOT_FOUND" }),
        );
      }
      return response(config, 200, {
        project_id: "project",
        name: "Notices",
        purpose: "Collect notices",
        status: "AWAITING_APPROVAL",
        email_enabled: false,
        current_analysis_id: "draft",
        current_job_id: null,
        sources: added ? [source, newSource] : [source],
      });
    });

    render(
      <QueryProvider>
        <AnalysisReviewFixture projectId="project" analysisId="draft" />
      </QueryProvider>,
    );
    const add = await screen.findByRole("button", { name: "+ Add source" });
    await waitFor(() => expect(add).toBeEnabled());
    const collectionRules = await screen.findByRole("button", {
      name: "3 Collection rules",
    });
    const steps = within(
      screen.getByRole("navigation", { name: "Review steps" }),
    );
    expect(collectionRules).toBeDisabled();
    fireEvent.click(collectionRules);
    expect(steps.getByRole("button", { current: "step" })).toHaveAccessibleName(
      "1 Sources",
    );
    await advanceToReviewStep(3);
    expect(steps.getByRole("button", { current: "step" })).toHaveAccessibleName(
      "3 Collection rules",
    );
    const sourcesStep = steps.getByRole("button", { name: "1 Sources" });
    expect(sourcesStep).toBeEnabled();
    expect(screen.getByRole("button", { name: "+ Add source" })).toBeEnabled();
    fireEvent.click(sourcesStep);
    expect(steps.getByRole("button", { current: "step" })).toHaveAccessibleName(
      "1 Sources",
    );
    expect(collectionRules).toBeEnabled();
    fireEvent.click(screen.getByRole("button", { name: "+ Add source" }));
    expect(
      screen.queryByRole("dialog", { name: "Add source" }),
    ).not.toBeInTheDocument();
    let url = screen.getByLabelText("Public list page URL");
    fireEvent.change(url, {
      target: { value: "https://example.test/discarded" },
    });
    fireEvent.click(
      screen.getByRole("button", { name: "Cancel adding source" }),
    );
    expect(
      screen.queryByRole("textbox", { name: "Public list page URL" }),
    ).not.toBeInTheDocument();
    expect(screen.getByRole("button", { name: "+ Add source" })).toHaveFocus();
    expect(submitted).not.toHaveBeenCalled();
    fireEvent.click(screen.getByRole("button", { name: "+ Add source" }));
    url = screen.getByLabelText("Public list page URL");
    expect(url).toHaveValue("");
    expect(url).toHaveFocus();
    const submit = screen.getByRole("button", { name: "Add to draft" });
    expect(submit).toBeDisabled();
    fireEvent.change(url, { target: { value: source.list_url } });
    fireEvent.click(submit);
    expect(
      screen.getByText("This URL is already in the project."),
    ).toBeVisible();
    expect(submitted).not.toHaveBeenCalled();
    fireEvent.click(
      screen.getByRole("button", { name: "Cancel adding source" }),
    );
    await advanceToReviewStep(3);
    fireEvent.click(screen.getByRole("button", { name: "+ Add source" }));
    url = screen.getByLabelText("Public list page URL");
    fireEvent.change(url, { target: { value: "example.test/new-source" } });
    fireEvent.click(screen.getByRole("button", { name: "Add to draft" }));
    await waitFor(() => expect(url).toHaveValue(""));
    expect(submitted).toHaveBeenCalledExactlyOnceWith({
      analysis_id: "draft",
      expected_revision: 1,
      list_url: newUrl,
    });
    expect(await screen.findByText("Analyzing new source…")).toBeVisible();
    const rowButton = `Edit list navigation for ${newUrl}`;
    expect(
      screen.queryByRole("button", { name: rowButton }),
    ).not.toBeInTheDocument();
    analysisFinished.resolve();
    expect(
      await screen.findByRole("button", { name: rowButton }),
    ).toBeVisible();
    expect(screen.getByRole("button", { name: "Edited title" })).toBeVisible();
  });

  it("shows the running analysis and goes straight to Sources when the poll returns a draft", async () => {
    const started = Promise.withResolvers<void>();
    const completed = Promise.withResolvers<void>();
    const schemaLoaded = Promise.withResolvers<void>();
    let draftReads = 0;
    adapter.mockImplementation(async (config: InternalAxiosRequestConfig) => {
      if (config.url?.endsWith("/analyses/draft")) {
        if (draftReads++ === 0) {
          await started.promise;
          return response(config, 200, {
            ...successfulDraft(1),
            status: "RUNNING",
            validation_status: null,
            candidate: null,
            sources: [],
          });
        }
        await completed.promise;
        return response(config, 200, successfulDraft(1));
      }
      if (config.url?.endsWith("/schema")) {
        await schemaLoaded.promise;
        return response(config, 200, {
          schema_version: null,
          fields: [],
        });
      }
      return response(config, 200, {
        project_id: "project",
        name: "Notices",
        purpose: "Collect notices",
        status: "AWAITING_APPROVAL",
        email_enabled: false,
        current_analysis_id: "draft",
        current_job_id: null,
        sources: [source],
      });
    });
    render(
      <QueryProvider>
        <AnalysisReviewFixture projectId="project" analysisId="draft" />
      </QueryProvider>,
    );
    const indicator = '[class*="animate-operation-progress"]';
    const skeleton = '[class*="animate-pulse"], [class*="animate-skeleton"]';
    expect(
      screen.getByRole("heading", { name: "Review analysis" }),
    ).toBeVisible();
    expect(
      screen.getByRole("heading", { name: "Sources" }).closest("section"),
    ).toHaveAttribute("aria-busy", "true");
    expect(document.querySelector(indicator)).toBeNull();
    started.resolve();
    const running = await screen.findByRole("heading", {
      name: "Analysis in progress",
    });
    expect(running).toBeVisible();
    const runningCard = running.closest("section");
    expect(runningCard?.querySelector(indicator)).toBeInTheDocument();
    expect(runningCard?.querySelector(skeleton)).toBeNull();
    expect(screen.queryByRole("dialog")).not.toBeInTheDocument();
    expect(
      screen.getByRole("link", { name: "Back to dashboard" }),
    ).toHaveAttribute("href", "/projects/project");
    expect(screen.queryByText("Needs review")).not.toBeInTheDocument();
    completed.resolve();
    const sources = await screen.findByRole(
      "heading",
      { name: "Sources" },
      { timeout: 3800 },
    );
    expect(sources).toBeVisible();
    expect(
      screen.getByRole("heading", { name: "Review analysis" }),
    ).toBeVisible();
    const sourcesSection = sources.closest("section");
    expect(sourcesSection).toHaveAttribute("aria-busy", "true");
    expect(sourcesSection?.querySelector(skeleton)).toBeInTheDocument();
    expect(
      screen
        .getByRole("navigation", { name: "Review steps" })
        .querySelector('[aria-current="step"]'),
    ).toHaveTextContent("1 Sources");
    expect(
      screen.queryByRole("button", { name: "2 Common fields" }),
    ).toBeNull();
    expect(screen.queryByText("Preparing review…")).not.toBeInTheDocument();
    expect(document.querySelector(indicator)).toBeNull();
    schemaLoaded.resolve();
    expect(
      await screen.findByRole("button", { name: "1 Sources" }),
    ).toHaveAttribute("aria-current", "step");
    expect(sourcesSection).not.toBeInTheDocument();
    expect(screen.getByText("Needs review")).toBeVisible();
  });

  it("opens the review dashboard when reentering a completed analysis with cached running status", async () => {
    const checked = Promise.withResolvers<void>();
    const cache = createQueryClient();
    cache.setQueryData<AnalysisSnapshot>(
      analysisKeys.draft("project", "draft"),
      {
        ...successfulDraft(1),
        status: "RUNNING",
        validation_status: null,
        candidate: null,
        recommendation_sample_count: null,
        sources: [],
      },
    );
    adapter.mockImplementation(async (config: InternalAxiosRequestConfig) => {
      if (config.url?.endsWith("/analyses/draft")) {
        await checked.promise;
        return response(config, 200, successfulDraft(1));
      }
      if (config.url?.endsWith("/schema")) {
        return response(config, 200, { schema_version: null, fields: [] });
      }
      return response(config, 200, {
        project_id: "project",
        name: "Notices",
        purpose: "Collect notices",
        status: "AWAITING_APPROVAL",
        email_enabled: false,
        current_analysis_id: "draft",
        current_job_id: null,
        sources: [source],
      });
    });

    render(
      <QueryClientProvider client={cache}>
        <AnalysisReviewFixture projectId="project" analysisId="draft" />
      </QueryClientProvider>,
    );
    expect(
      screen.getByRole("heading", { name: "Review analysis" }),
    ).toBeVisible();
    expect(
      screen.getByRole("heading", { name: "Sources" }).closest("section"),
    ).toHaveAttribute("aria-busy", "true");
    expect(
      screen.queryByRole("heading", { name: "Analysis in progress" }),
    ).not.toBeInTheDocument();
    checked.resolve();
    expect(
      await screen.findByRole("button", { name: "1 Sources" }),
    ).toBeVisible();
    expect(
      screen.queryByRole("heading", { name: "Analysis in progress" }),
    ).not.toBeInTheDocument();
  });

  it("keeps an invalid URL template in the editor before sending a valid draft update", async () => {
    const patchDraft = vi.fn();
    let revision = 1;
    const template = {
      type: "URL_TEMPLATE",
      url_template: "https://example.test/list?page={value}",
      start: 1,
      step: 1,
    };
    adapter.mockImplementation(async (config: InternalAxiosRequestConfig) => {
      if (config.url?.endsWith("/candidate")) {
        patchDraft(JSON.parse(String(config.data)));
        revision++;
        return response(config, 202, {
          analysis_id: "draft",
          candidate_revision: revision,
          validation_status: "PENDING",
        });
      }
      if (config.url?.endsWith("/schema"))
        return response(config, 200, {
          schema_version: null,
          fields: [],
        });
      if (config.url?.endsWith("/analyses/draft")) {
        const analysis = successfulDraft(revision);
        analysis.candidate.source_rules = [
          {
            ...draftRule,
            navigation: {
              ...draftRule.navigation,
              pagination: {
                ...template,
                scroll_container_selector: null,
              },
            },
          },
        ];
        return response(config, 200, analysis);
      }
      return response(config, 200, {
        project_id: "project",
        name: "Notices",
        purpose: "Collect notices",
        status: "AWAITING_APPROVAL",
        email_enabled: false,
        current_analysis_id: "draft",
        current_job_id: null,
        sources: [source],
      });
    });
    render(
      <QueryProvider>
        <AnalysisReviewFixture projectId="project" analysisId="draft" />
      </QueryProvider>,
    );
    const collectionRules = await screen.findByRole("button", {
      name: "3 Collection rules",
    });
    const steps = within(
      screen.getByRole("navigation", { name: "Review steps" }),
    );
    expect(collectionRules).toBeDisabled();
    fireEvent.click(collectionRules);
    expect(steps.getByRole("button", { current: "step" })).toHaveAccessibleName(
      "1 Sources",
    );
    await advanceToReviewStep(3);
    expect(steps.getByRole("button", { current: "step" })).toHaveAccessibleName(
      "3 Collection rules",
    );
    const samplesStep = steps.getByRole("button", { name: "4 Samples" });
    const approvalStep = steps.getByRole("button", {
      name: "5 Review & approve",
    });
    expect(samplesStep).toBeDisabled();
    await advanceToReviewStep(4);
    const sourcesStep = steps.getByRole("button", { name: "1 Sources" });
    expect(sourcesStep).toBeEnabled();
    fireEvent.click(sourcesStep);
    expect(steps.getByRole("button", { current: "step" })).toHaveAccessibleName(
      "1 Sources",
    );
    expect(samplesStep).toBeEnabled();
    expect(approvalStep).toBeDisabled();
    fireEvent.click(approvalStep);
    expect(sourcesStep).toHaveAttribute("aria-current", "step");
    fireEvent.click(samplesStep);
    expect(samplesStep).toHaveAttribute("aria-current", "step");
    fireEvent.click(collectionRules);
    expect(collectionRules).toHaveAttribute("aria-current", "step");
    fireEvent.click(
      screen.getByRole("button", {
        name: "Edit list navigation for https://example.test/list",
      }),
    );
    const editor = within(
      await screen.findByRole("dialog", { name: "Edit list navigation" }),
    );
    const templateInput = editor.getByLabelText("List URL template");
    const stepInput = editor.getByLabelText("Step");
    const save = editor.getByRole("button", { name: "Save draft" });

    fireEvent.change(templateInput, {
      target: { value: "https://?page={value}" },
    });
    fireEvent.click(save);
    expect(await editor.findByRole("alert")).toHaveTextContent(/absolute HTTP/);
    expect(templateInput).toHaveValue("https://?page={value}");
    expect(patchDraft).not.toHaveBeenCalled();

    fireEvent.change(templateInput, {
      target: { value: "example.test/list/{value}?category=public" },
    });
    fireEvent.blur(templateInput);
    expect(templateInput).toHaveValue(
      "https://example.test/list/{value}?category=public",
    );
    fireEvent.change(stepInput, { target: { value: "2147483648" } });
    fireEvent.click(save);
    expect(await editor.findByRole("alert")).toHaveTextContent(/2147483647/);
    expect(patchDraft).not.toHaveBeenCalled();

    fireEvent.change(stepInput, { target: { value: "2" } });
    fireEvent.change(templateInput, {
      target: { value: "example.test/list/{value}?category=public" },
    });
    fireEvent.click(save);
    await waitFor(() =>
      expect(patchDraft).toHaveBeenCalledExactlyOnceWith({
        expected_revision: 1,
        source_rules: [
          {
            project_source_id: source.project_source_id,
            navigation: {
              ...draftRule.navigation,
              pagination: {
                type: "URL_TEMPLATE",
                url_template:
                  "https://example.test/list/{value}?category=public",
                start: 1,
                step: 2,
              },
            },
          },
        ],
      }),
    );
  });

  it("keeps unsaved field and source edits until the user confirms discarding them", async () => {
    adapter.mockImplementation(async (config: InternalAxiosRequestConfig) => {
      if (config.url?.endsWith("/schema"))
        return response(config, 200, {
          schema_version: 1,
          fields: [initialField],
        });
      if (config.url?.endsWith("/analyses/draft"))
        return response(config, 200, successfulDraft(1));
      return response(config, 200, {
        project_id: "project",
        name: "Notices",
        purpose: "Collect notices",
        status: "AWAITING_APPROVAL",
        email_enabled: false,
        current_analysis_id: "draft",
        current_job_id: null,
        sources: [source],
      });
    });
    render(
      <QueryProvider>
        <AnalysisReviewFixture projectId="project" analysisId="draft" />
      </QueryProvider>,
    );

    fireEvent.click(
      await screen.findByRole("button", { name: "+ Add source" }),
    );
    const url = await screen.findByLabelText("Public list page URL");
    const next = screen.getByRole("button", { name: "Next · Common fields" });
    const nextUrl = "https://example.test/notices";
    fireEvent.change(url, { target: { value: nextUrl } });
    const leave = vi.spyOn(window, "confirm");
    try {
      leave.mockReturnValueOnce(false).mockReturnValueOnce(true);
      fireEvent.click(next);
      expect(url).toHaveValue(nextUrl);
      fireEvent.click(next);
      expect(
        screen.queryByLabelText("Public list page URL"),
      ).not.toBeInTheDocument();
    } finally {
      leave.mockRestore();
    }
    fireEvent.click(screen.getByRole("button", { name: "1 Sources" }));
    fireEvent.click(screen.getByRole("button", { name: "+ Add source" }));
    expect(screen.getByLabelText("Public list page URL")).toHaveValue("");

    await advanceToReviewStep(2);
    fireEvent.click(screen.getByRole("button", { name: "Edit Title" }));
    const editor = await screen.findByRole("dialog", {
      name: "Edit common field",
    });
    const name = within(editor).getByLabelText("Display name");
    fireEvent.change(name, { target: { value: "Notice title" } });
    const unload = new Event("beforeunload", { cancelable: true });
    window.dispatchEvent(unload);
    expect(unload.defaultPrevented).toBe(true);

    fireEvent.click(within(editor).getByRole("button", { name: "Cancel" }));
    const discard = await screen.findByRole("alertdialog", {
      name: "Discard unsaved edits?",
    });
    fireEvent.click(
      within(discard).getByRole("button", { name: "Keep editing" }),
    );
    expect(name).toHaveValue("Notice title");

    fireEvent(editor, new Event("cancel", { bubbles: true, cancelable: true }));
    fireEvent.click(
      within(await screen.findByRole("alertdialog")).getByRole("button", {
        name: "Discard edits",
      }),
    );
    expect(editor).not.toBeInTheDocument();
    const cleanUnload = new Event("beforeunload", { cancelable: true });
    window.dispatchEvent(cleanUnload);
    expect(cleanUnload.defaultPrevented).toBe(false);
    expect(
      adapter.mock.calls.every(([request]) => request.method === "get"),
    ).toBe(true);
  });

  it("shows the selected rule and its server sample while editing a connector", async () => {
    const draft = successfulDraft(4);
    adapter.mockImplementation(async (config: InternalAxiosRequestConfig) => {
      if (config.url?.endsWith("/schema"))
        return response(config, 200, {
          schema_version: 1,
          fields: [initialField],
        });
      if (config.url?.endsWith("/analyses/draft"))
        return response(config, 200, {
          ...draft,
          sources: [
            {
              ...draft.sources[0],
              sample_revision: 2,
              samples: [
                {
                  sample_index: 0,
                  source_url: "https://example.test/notices/47",
                  fields: [
                    {
                      field_id: "title",
                      raw_values: ["untidy title"],
                      match_count: 1,
                      value: "Title",
                      status: "SUCCESS",
                      error: null,
                      failure_expires_at: null,
                    },
                  ],
                },
              ],
            },
            draft.sources[1],
          ],
        });
      return response(config, 200, {
        project_id: "project",
        name: "Notices",
        purpose: "Collect notices",
        status: "AWAITING_APPROVAL",
        email_enabled: false,
        current_analysis_id: "draft",
        current_job_id: null,
        sources: [source],
      });
    });
    render(
      <QueryProvider>
        <AnalysisReviewFixture projectId="project" analysisId="draft" />
      </QueryProvider>,
    );
    await advanceToReviewStep(3);
    fireEvent.click(
      screen.getByRole("button", { name: /Edit Title rule for/ }),
    );
    const drawer = within(
      await screen.findByRole("dialog", { name: "Collection rule" }),
    );
    expect(drawer.getByRole("radio", { name: "List page" })).toBeChecked();
    expect(drawer.getByLabelText("List page CSS selector")).toHaveValue(
      ".title",
    );
    expect(
      drawer.getByText("Validation sample · revision 2 · 1 match"),
    ).toBeVisible();
    expect(drawer.getByText("untidy title")).toBeVisible();
    expect(drawer.getByText("Result: Title")).toBeVisible();
    fireEvent.click(drawer.getByRole("radio", { name: "Detail page" }));
    expect(drawer.getByLabelText("Detail page CSS selector")).toBeVisible();
    expect(drawer.getByLabelText("Open selector")).toBeVisible();
    expect(
      drawer.getByText("Validation sample · revision 2 · 1 match"),
    ).toBeVisible();
    expect(drawer.getByRole("button", { name: "Save to draft" })).toBeVisible();
  });

  it("distinguishes validating, unavailable and reloadable sample results", async () => {
    let status: "PENDING" | "UNVERIFIABLE" | "PASSED" = "PENDING";
    let readFails = false;
    const draft = successfulDraft(1);
    const client = createQueryClient();
    adapter.mockImplementation(async (config: InternalAxiosRequestConfig) => {
      if (config.url?.endsWith("/schema")) {
        return response(config, 200, { schema_version: null, fields: [] });
      }
      if (config.url?.endsWith("/analyses/draft")) {
        if (readFails) {
          throw new AxiosError(
            "Unavailable",
            undefined,
            config,
            undefined,
            await response(config, 503, { code: "SERVICE_UNAVAILABLE" }),
          );
        }
        return response(config, 200, {
          ...draft,
          validation_status: status,
          recommendation_sample_count: 1,
          sources: [
            {
              ...draft.sources[0],
              sample_revision: status === "UNVERIFIABLE" ? null : 1,
              samples:
                status === "UNVERIFIABLE"
                  ? []
                  : [
                      {
                        sample_index: 0,
                        source_url: null,
                        fields: [
                          {
                            field_id: "title",
                            raw_values: [],
                            match_count: 0,
                            value: null,
                            status: "SUCCESS",
                            error: null,
                            failure_expires_at: null,
                          },
                        ],
                      },
                    ],
            },
          ],
        });
      }
      return response(config, 200, {
        project_id: "project",
        name: "Notices",
        purpose: "Collect notices",
        status: "AWAITING_APPROVAL",
        email_enabled: false,
        current_analysis_id: "draft",
        current_job_id: null,
        sources: [source],
      });
    });
    render(
      <QueryClientProvider client={client}>
        <AnalysisReviewFixture projectId="project" analysisId="draft" />
      </QueryClientProvider>,
    );
    await advanceToReviewStep(4);
    expect(
      screen.getByRole("heading", { name: "Validating your draft" }),
    ).toBeVisible();
    expect(screen.queryByRole("table")).not.toBeInTheDocument();
    expect(
      screen.queryByText("Small recommendation sample"),
    ).not.toBeInTheDocument();

    const refresh = () =>
      act(() =>
        client.refetchQueries({
          queryKey: analysisKeys.draft("project", "draft"),
        }),
      );
    status = "UNVERIFIABLE";
    await refresh();
    expect(
      await screen.findByRole("heading", { name: "Samples unavailable" }),
    ).toBeVisible();
    expect(
      screen.queryByRole("heading", { name: "Validating your draft" }),
    ).not.toBeInTheDocument();

    readFails = true;
    await refresh();
    expect(
      await screen.findByRole("heading", {
        name: "Samples could not be loaded",
      }),
    ).toBeVisible();
    status = "PASSED";
    readFails = false;
    fireEvent.click(screen.getByRole("button", { name: "Reload samples" }));
    const result = await screen.findByRole("cell", { name: "null" });
    fireEvent.click(result);
    expect(
      screen.queryByRole("button", { name: /View details for/ }),
    ).not.toBeInTheDocument();
    expect(screen.queryByRole("dialog")).not.toBeInTheDocument();
  });

  it("opens the exact rule and failed sample from a multi-source draft", async () => {
    const secondarySource = {
      ...source,
      project_source_id: "secondary",
      list_url: "https://example.test/updates",
    };
    const draft = successfulDraft(4);
    const earlier = {
      field_id: "title",
      raw_values: ["earlier success"],
      match_count: 1,
      value: "Earlier result",
      status: "SUCCESS",
      error: null,
      failure_expires_at: null,
    };
    const failed = {
      ...earlier,
      raw_values: ["unparseable sample"],
      value: null,
      status: "FAILED",
      error: { code: "PARSER_FAILED", message: "Could not parse the title." },
      failure_expires_at: "2026-12-01T00:00:00Z",
    };
    const categoryField = {
      ...initialField,
      field_id: "category",
      api_name: "category",
      display_name: "Category",
    };
    const category = {
      ...earlier,
      field_id: "category",
      raw_values: ["category raw text"],
      value: "Notices",
    };
    adapter.mockImplementation(async (config: InternalAxiosRequestConfig) => {
      if (config.url?.endsWith("/schema"))
        return response(config, 200, {
          schema_version: 1,
          fields: [initialField],
        });
      if (config.url?.endsWith("/analyses/draft"))
        return response(config, 200, {
          ...draft,
          validation_status: "FAILED",
          candidate: {
            ...draft.candidate,
            fields: [categoryField, { ...initialField, display_order: 1 }],
            source_rules: [
              draftRule,
              {
                ...draftRule,
                project_source_id: "secondary",
                navigation: {
                  ...draftRule.navigation,
                  list_url: secondarySource.list_url,
                },
                field_connectors: [
                  {
                    ...draftRule.field_connectors[0],
                    selector: ".second-title",
                  },
                  {
                    ...draftRule.field_connectors[0],
                    field_id: "category",
                    selector: ".category",
                  },
                ],
              },
            ],
          },
          sources: [
            {
              ...draft.sources[0],
              samples: [
                { sample_index: 0, source_url: null, fields: [earlier] },
              ],
            },
            {
              ...draft.sources[0],
              project_source_id: "secondary",
              sample_revision: 4,
              samples: [
                { sample_index: 0, source_url: null, fields: [earlier] },
                {
                  sample_index: 1,
                  source_url: "https://example.test/updates/bad",
                  fields: [category, failed],
                },
              ],
            },
          ],
        });
      return response(config, 200, {
        project_id: "project",
        name: "Notices",
        purpose: "Collect notices",
        status: "AWAITING_APPROVAL",
        email_enabled: false,
        current_analysis_id: "draft",
        current_job_id: null,
        sources: [source, secondarySource],
      });
    });
    const client = new QueryClient();
    render(
      <QueryClientProvider client={client}>
        <AnalysisReviewFixture projectId="project" analysisId="draft" />
      </QueryClientProvider>,
    );
    await advanceToReviewStep(4);
    expect(
      screen.getByText("2 valid samples · Fewer than 10 samples are available"),
    ).toBeVisible();
    fireEvent.click(screen.getByRole("cell", { name: "Notices" }));
    fireEvent.click(screen.getAllByRole("cell", { name: "Not present" })[0]);
    expect(screen.queryByRole("dialog")).not.toBeInTheDocument();
    const trigger = screen.getByRole("button", {
      name: "View details for Title, sample 2 from https://example.test/updates",
    });
    expect(screen.getAllByRole("button", { name: /View details for/ })).toEqual(
      [trigger],
    );
    trigger.focus();
    fireEvent.click(trigger);
    fireEvent.click(
      within(screen.getByRole("dialog", { name: "Sample 2" })).getByRole(
        "button",
        { name: "Close" },
      ),
    );
    await waitFor(() => expect(trigger).toHaveFocus());
    fireEvent.click(trigger);
    const sampleDetails = within(
      screen.getByRole("dialog", { name: "Sample 2" }),
    );
    expect(sampleDetails.getByText("unparseable sample")).toBeVisible();
    expect(
      sampleDetails.getByText("The field value could not be parsed."),
    ).toBeVisible();
    expect(
      sampleDetails.queryByText("category raw text"),
    ).not.toBeInTheDocument();
    fireEvent.click(sampleDetails.getByRole("button", { name: "Review rule" }));
    expect(
      screen.queryByRole("dialog", { name: "Sample 2" }),
    ).not.toBeInTheDocument();
    const editor = within(
      await screen.findByRole("dialog", { name: "Collection rule" }),
    );
    expect(editor.getByLabelText("List page CSS selector")).toHaveValue(
      ".second-title",
    );
    const evidence = within(
      editor.getByRole("region", { name: "Rule validation sample" }),
    );
    expect(
      evidence.getByText("Validation sample 2 · revision 4 · 1 match"),
    ).toBeVisible();
    expect(evidence.getByText("unparseable sample")).toBeVisible();
    expect(
      evidence.getByText("The field value could not be parsed."),
    ).toBeVisible();
    expect(
      evidence.getByText("https://example.test/updates/bad"),
    ).toBeVisible();
    expect(evidence.queryByText("earlier success")).not.toBeInTheDocument();

    const cacheKey = ["projects", "project", "analysis", "draft"];
    await act(async () => {
      client.setQueryData<AnalysisSnapshot>(
        cacheKey,
        (latest) =>
          latest && {
            ...latest,
            candidate_revision: 5,
            sources: latest.sources.map((item) =>
              item.project_source_id === "secondary"
                ? { ...item, sample_revision: 5 }
                : item,
            ),
          },
      );
    });
    expect(
      await evidence.findByText(
        "This sample is no longer available in the current validation results.",
      ),
    ).toBeVisible();
    expect(evidence.queryByText("unparseable sample")).not.toBeInTheDocument();
  });

  it("keeps a rejected connector open and describes its selector with the server's validation issue", async () => {
    const writes = vi.fn();
    let revision = 1;
    adapter.mockImplementation(async (config: InternalAxiosRequestConfig) => {
      if (config.url?.endsWith("/candidate")) {
        const payload = JSON.parse(String(config.data));
        writes(payload);
        if (
          payload.source_rules[0].field_connectors[0].selector ===
          ".notice-title"
        ) {
          revision = 2;
          return response(config, 202, {
            analysis_id: "draft",
            candidate_revision: revision,
            validation_status: "PENDING",
          });
        }
        throw new AxiosError(
          "Invalid",
          "ERR_BAD_REQUEST",
          config,
          null,
          response(config, 422, {
            code: "INVALID_CANDIDATE",
            errors: [
              {
                path: "source_rules[0].field_connectors[0].selector",
                message: "선택자를 확인하세요.",
              },
            ],
          }),
        );
      }
      if (config.url?.endsWith("/schema"))
        return response(config, 200, {
          schema_version: 1,
          fields: [initialField],
        });
      if (config.url?.endsWith("/analyses/draft"))
        return response(config, 200, successfulDraft(revision));
      return response(config, 200, {
        project_id: "project",
        name: "Notices",
        purpose: "Collect notices",
        status: "AWAITING_APPROVAL",
        email_enabled: false,
        current_analysis_id: "draft",
        current_job_id: null,
        sources: [source],
      });
    });
    render(
      <QueryProvider>
        <AnalysisReviewFixture projectId="project" analysisId="draft" />
      </QueryProvider>,
    );
    await advanceToReviewStep(3);
    fireEvent.click(
      screen.getByRole("button", { name: /Edit Title rule for/ }),
    );
    const drawer = within(
      await screen.findByRole("dialog", { name: "Collection rule" }),
    );
    const selector = drawer.getByLabelText("List page CSS selector");
    fireEvent.change(selector, { target: { value: ".unsupported-selector" } });
    fireEvent.click(drawer.getByRole("button", { name: "Save to draft" }));
    expect(await drawer.findByRole("alert")).toHaveTextContent(
      "Check this CSS selector.",
    );
    expect(selector).toHaveValue(".unsupported-selector");
    expect(selector).toHaveAttribute("aria-invalid", "true");
    expect(selector).toHaveAccessibleDescription("Check this CSS selector.");
    expect(writes).toHaveBeenCalledExactlyOnceWith({
      expected_revision: 1,
      source_rules: [
        {
          project_source_id: "source",
          field_connectors: [
            {
              field_id: "title",
              location: "LIST",
              selector: ".unsupported-selector",
              extract: { type: "TEXT", attribute: null },
              parser: null,
              detail_navigation: null,
            },
          ],
        },
      ],
    });
    fireEvent.change(selector, { target: { value: ".notice-title" } });
    fireEvent.click(drawer.getByRole("button", { name: "Save to draft" }));
    await screen.findByText(/Draft · Revision 2/);
    expect(screen.queryByRole("dialog")).not.toBeInTheDocument();
    expect(
      screen.queryByText("Check this CSS selector."),
    ).not.toBeInTheDocument();
    expect(writes).toHaveBeenCalledTimes(2);
  });

  it("requires matching validation, preserves edits across a 409, and separates approval receipt from completion", async () => {
    let revision = 1;
    let gets = 0;
    const patches: unknown[] = [];
    const approvals: unknown[] = [];
    adapter.mockImplementation(async (config: InternalAxiosRequestConfig) => {
      const url = config.url;
      if (url?.endsWith("/schema")) {
        throw new AxiosError(
          "Missing",
          "ERR_BAD_REQUEST",
          config,
          null,
          response(config, 404, {}),
        );
      }
      if (url?.endsWith("/approve")) {
        approvals.push(JSON.parse(String(config.data)));
        return response(config, 202, { job_id: "approved-collection" });
      }
      if (url?.endsWith("/candidate")) {
        patches.push(JSON.parse(String(config.data)));
        if (patches.length === 1) {
          revision = 2;
          throw new AxiosError(
            "Conflict",
            "ERR_BAD_REQUEST",
            config,
            null,
            response(config, 409, {
              code: "REVISION_CONFLICT",
              current_revision: 2,
            }),
          );
        }
        revision = 3;
        gets = 0;
        return response(config, 202, {
          analysis_id: "draft",
          candidate_revision: 3,
          validation_status: "PENDING",
        });
      }
      if (url?.endsWith("/analyses/draft")) {
        gets++;
        const pending = revision === 3 && gets === 1;
        return response(config, 200, {
          analysis_id: "draft",
          status: "READY",
          candidate_revision: revision,
          validation_status: pending ? "PENDING" : "PASSED",
          recommendation_sample_count: revision === 3 ? 10 : 4,
          candidate: {
            fields: [
              {
                ...initialField,
                description: revision >= 2 ? "Edited by another user" : null,
                recommendation_reason:
                  "Related titles were found across sources.",
              },
            ],
            source_rules: [draftRule],
            excluded_project_source_ids: ["failed-source"],
          },
          sources: [
            {
              project_source_id: "source",
              status: "SUCCEEDED",
              validation_revision: revision === 1 || pending ? 0 : revision,
              sample_revision: 1,
              samples: [],
              error: null,
            },
            {
              project_source_id: "failed-source",
              status: "FAILED",
              validation_revision: null,
              sample_revision: null,
              samples: [],
              error: {
                code: "EXTRACTION_FAILED",
                message: "No matching element",
              },
            },
          ],
        });
      }
      return response(config, 200, {
        project_id: "project",
        name: "Notices",
        purpose: "Collect notices",
        status: "AWAITING_APPROVAL",
        email_enabled: false,
        current_analysis_id: "draft",
        current_job_id: null,
        sources: [source],
      });
    });

    const reviewing = render(
      <QueryProvider>
        <AnalysisReviewFixture projectId="project" analysisId="draft" />
      </QueryProvider>,
    );
    expect(
      await screen.findByRole("heading", { name: "Review analysis" }),
    ).toBeVisible();
    expect(await screen.findByText("Complete")).toBeVisible();
    expect(screen.getByRole("button", { name: "1 Sources" })).toHaveAttribute(
      "aria-current",
      "step",
    );
    expect(
      screen.queryByRole("button", { name: "Review analysis" }),
    ).not.toBeInTheDocument();
    expect(screen.getByText("Complete")).toHaveClass("text-status-ready");
    fireEvent.click(screen.getByRole("button", { name: "View details" }));
    const sourceDetails = screen.getByRole("dialog", {
      name: "Source details",
    });
    expect(sourceDetails).toHaveAttribute("data-placement", "drawer");
    expect(
      within(sourceDetails).getByRole("link", { name: source.list_url }),
    ).toBeVisible();
    expect(within(sourceDetails).getByText("Available samples")).toBeVisible();
    const bounds = vi
      .spyOn(sourceDetails, "getBoundingClientRect")
      .mockReturnValue(new DOMRect(400, 0, 400, 700));
    function pointerDown(clientX: number) {
      fireEvent(
        sourceDetails,
        new MouseEvent("pointerdown", {
          bubbles: true,
          button: 0,
          clientX,
          clientY: 60,
        }),
      );
    }
    pointerDown(420);
    fireEvent.click(sourceDetails, { clientX: 420, clientY: 60 });
    expect(sourceDetails).toHaveAttribute("open");
    pointerDown(420);
    fireEvent.click(sourceDetails, { clientX: 50, clientY: 60 });
    expect(sourceDetails).toHaveAttribute("open");
    pointerDown(50);
    fireEvent.click(sourceDetails, { clientX: 50, clientY: 60 });
    expect(sourceDetails).not.toBeInTheDocument();
    bounds.mockRestore();

    fireEvent.click(
      screen.getByRole("button", { name: /Excluded\. View details for / }),
    );
    const excludedDetails = screen.getByRole("dialog", {
      name: "Source details",
    });
    expect(
      within(excludedDetails).getByText("The field could not be extracted."),
    ).toBeVisible();
    fireEvent.click(
      within(excludedDetails).getByRole("button", { name: "Close" }),
    );
    expect(screen.getByText("Small recommendation sample")).toBeVisible();
    await advanceToReviewStep(5);
    expect(
      screen.getByRole("button", { name: "Approve & start collection" }),
    ).toBeDisabled();

    fireEvent.click(screen.getByRole("button", { name: "2 Common fields" }));
    const fieldsTable = screen.getByRole("table");
    expect(within(fieldsTable).getByText("Suggested")).toHaveClass(
      "bg-secondary",
    );
    const rationale = screen.getByRole("region", {
      name: "Recommendation rationale",
    });
    const notice = within(rationale).getByRole("status");
    expect(notice).toHaveTextContent("used 4 of the 10 recommended records");
    expect(fieldsTable.compareDocumentPosition(notice)).toBe(
      Node.DOCUMENT_POSITION_FOLLOWING,
    );
    expect(
      screen.queryByText("Small recommendation sample"),
    ).not.toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Cancel draft" })).toBeVisible();

    const editTitle = within(fieldsTable).getByRole("button", {
      name: "Edit Title",
    });
    fireEvent.click(editTitle);
    expect(editTitle).toHaveAttribute("aria-current", "true");
    expect(editTitle.closest("tr")).toHaveClass("bg-secondary");
    const dialog = await screen.findByRole("dialog", {
      name: "Edit common field",
    });
    const displayName = within(dialog).getByLabelText("Display name");
    fireEvent.change(displayName, { target: { value: "Notice title" } });
    fireEvent.click(within(dialog).getByRole("button", { name: "Save draft" }));
    fireEvent.click(
      await within(dialog).findByRole("button", {
        name: "Keep edits and use revision 2",
      }),
    );
    expect(displayName).toHaveValue("Notice title");
    fireEvent.click(within(dialog).getByRole("button", { name: "Save draft" }));
    await screen.findByText(/Draft saved\. Rechecking/);
    await waitFor(() =>
      expect(
        screen.queryByText("Small recommendation sample"),
      ).not.toBeInTheDocument(),
    );
    expect(patches).toEqual([
      {
        expected_revision: 1,
        fields: [{ field_id: "title", display_name: "Notice title" }],
      },
      {
        expected_revision: 2,
        fields: [{ field_id: "title", display_name: "Notice title" }],
      },
    ]);

    await advanceToReviewStep(5);
    const approve = screen.getByRole("button", {
      name: "Approve & start collection",
    });
    expect(approve).toBeDisabled();
    await waitFor(() => expect(approve).toBeEnabled(), { timeout: 3_000 });
    const footer = approve.closest("footer")!;
    expect(
      within(footer).getByRole("button", { name: "Back · Samples" }),
    ).toBeVisible();
    expect(
      within(footer).getByRole("button", { name: "Cancel draft" }),
    ).toBeVisible();
    fireEvent.click(approve);
    fireEvent.click(approve);
    expect(screen.queryByRole("alertdialog")).not.toBeInTheDocument();
    await screen.findByRole("heading", { name: "Approval received" });
    expect(approvals).toEqual([{ candidate_revision: 3 }]);
    expect(
      screen.getByRole("link", { name: "Open project dashboard" }),
    ).toHaveAttribute("href", "/projects/project?job=approved-collection");
    reviewing.unmount();
    render(
      <QueryProvider>
        <AnalysisReviewFixture projectId="project" analysisId="draft" />
      </QueryProvider>,
    );
    expect(
      await screen.findByRole("heading", { name: "Approval received" }),
    ).toBeVisible();
    expect(approvals).toHaveLength(1);
  });

  it("checks the retry job in the same project and refreshes the source results", async () => {
    let retried = false;
    let completed = false;
    const jobs: unknown[] = [];
    adapter.mockImplementation(async (config: InternalAxiosRequestConfig) => {
      const url = config.url;
      if (url?.endsWith("/sources/source/retry")) {
        retried = true;
        return response(config, 202, { job_id: "source-retry" });
      }
      if (url?.endsWith("/jobs/source-retry")) {
        jobs.push(config.params);
        completed = true;
        return response(config, 200, {
          job_id: "source-retry",
          status: "SUCCEEDED",
        });
      }
      if (url?.endsWith("/schema")) {
        return response(config, 200, {
          schema_version: 1,
          fields: [initialField],
        });
      }
      if (url?.endsWith("/analyses/draft")) {
        return response(config, 200, {
          analysis_id: "draft",
          status: completed ? "READY" : "FAILED",
          candidate_revision: completed ? 2 : 1,
          validation_status: completed ? "PASSED" : "FAILED",
          candidate: completed
            ? {
                fields: [initialField],
                source_rules: [draftRule],
                excluded_project_source_ids: [],
              }
            : null,
          sources: [
            {
              project_source_id: "source",
              status: completed ? "SUCCEEDED" : "FAILED",
              validation_revision: completed ? 2 : null,
              sample_revision: null,
              samples: [],
              error: completed ? null : { code: "SOURCE_UNAVAILABLE" },
            },
          ],
        });
      }
      return response(config, 200, {
        project_id: "project",
        name: "Notices",
        purpose: "Collect notices",
        status: "AWAITING_APPROVAL",
        email_enabled: false,
        current_analysis_id: "draft",
        current_job_id: null,
        sources: [source],
      });
    });

    render(
      <QueryProvider>
        <AnalysisReviewFixture projectId="project" analysisId="draft" />
      </QueryProvider>,
    );
    await screen.findByRole("heading", { name: "Analysis needs review" });
    fireEvent.click(screen.getByRole("button", { name: "Retry source" }));
    await screen.findByRole("heading", { name: "Edit collection settings" });
    expect(retried).toBe(true);
    expect(jobs).toEqual([{ project_id: "project" }]);
    expect(
      screen.queryByRole("button", { name: "Retry source" }),
    ).not.toBeInTheDocument();
  });
  it("rebases source attachment explicitly and leaves removal as an unapproved draft", async () => {
    let revision = 1;
    let attached = false;
    let removed = false;
    const attachments: unknown[] = [];
    const removals: unknown[] = [];
    const newUrl = "https://example.test/other?type=open";
    adapter.mockImplementation(async (config: InternalAxiosRequestConfig) => {
      if (config.url?.endsWith("/schema"))
        return response(config, 200, {
          schema_version: 1,
          fields: [initialField],
        });
      if (config.url?.endsWith("/sources") && config.method === "post") {
        attachments.push(JSON.parse(String(config.data)));
        if (attachments.length === 1) {
          revision = 2;
          throw new AxiosError(
            "Conflict",
            "ERR_BAD_REQUEST",
            config,
            null,
            response(config, 409, {
              error: {
                code: "REVISION_CONFLICT",
                details: { current_revision: 2 },
                message: "Changed",
                retryable: false,
              },
            }),
          );
        }
        attached = true;
        revision = 3;
        return response(config, 201, {
          analysis_id: "draft",
          project_source_id: "new-source",
          candidate_revision: revision,
          job_id: "attach-job",
        });
      }
      if (config.url?.endsWith("/attach-job")) {
        expect(config.params).toEqual({ project_id: "project" });
        return response(config, 200, {
          job_id: "attach-job",
          status: "SUCCEEDED",
        });
      }
      if (
        config.url?.endsWith("/sources/source") &&
        config.method === "delete"
      ) {
        removals.push(config.params);
        removed = true;
        revision = 4;
        return response(config, 200, {
          analysis_id: "draft",
          candidate_revision: revision,
        });
      }
      if (config.url?.endsWith("/analyses/draft")) {
        const makeResult = (id: string) => ({
          project_source_id: id,
          status: "SUCCEEDED",
          validation_revision: revision,
          sample_revision: revision,
          samples: [],
          error: null,
        });
        return response(config, 200, {
          analysis_id: "draft",
          status: "READY",
          candidate_revision: revision,
          validation_status: "PASSED",
          candidate: {
            fields: [initialField],
            source_rules: attached
              ? [draftRule, { ...draftRule, project_source_id: "new-source" }]
              : [draftRule],
            excluded_project_source_ids: removed ? ["source"] : [],
          },
          sources: attached
            ? [makeResult("source"), makeResult("new-source")]
            : [makeResult("source")],
        });
      }
      expect(config.url).toBe("/control/v1/projects/project");
      return response(config, 200, {
        project_id: "project",
        name: "Notices",
        purpose: "Collect notices",
        status: "AWAITING_APPROVAL",
        email_enabled: false,
        current_analysis_id: "draft",
        current_job_id: null,
        sources: attached
          ? [
              source,
              { ...source, project_source_id: "new-source", list_url: newUrl },
            ]
          : [source],
      });
    });
    render(
      <QueryProvider>
        <AnalysisReviewFixture
          projectId="project"
          analysisId="draft"
          selectedSource="source"
        />
      </QueryProvider>,
    );
    fireEvent.click(
      await screen.findByRole("button", { name: "+ Add source" }),
    );
    const input = await screen.findByLabelText("Public list page URL");
    fireEvent.change(input, {
      target: { value: newUrl.slice("https://".length) },
    });
    fireEvent.click(screen.getByRole("button", { name: "Add to draft" }));
    expect(
      await screen.findByText(
        /Review the latest revision and submit the source change/,
      ),
    ).toBeVisible();
    await waitFor(() =>
      expect(
        screen.getByRole("button", { name: "Add to draft" }),
      ).toBeEnabled(),
    );
    expect(input).toHaveValue(newUrl);
    expect(attachments).toHaveLength(1);
    fireEvent.click(screen.getByRole("button", { name: "Add to draft" }));
    await waitFor(() => expect(input).toHaveValue(""));
    expect(attachments).toEqual([
      { analysis_id: "draft", expected_revision: 1, list_url: newUrl },
      { analysis_id: "draft", expected_revision: 2, list_url: newUrl },
    ]);
    await waitFor(() =>
      expect(
        screen.getAllByRole("button", { name: "Review removal" })[0],
      ).toBeEnabled(),
    );
    fireEvent.click(
      screen.getAllByRole("button", { name: "Review removal" })[0],
    );
    const dialog = await screen.findByRole("alertdialog");
    expect(removals).toHaveLength(0);
    fireEvent.click(
      within(dialog).getByRole("button", { name: "Remove in draft" }),
    );
    await screen.findByText(/Source removal added to the draft/);
    expect(removals).toEqual([{ analysis_id: "draft", expected_revision: 3 }]);
    await advanceToReviewStep(5);
    expect(
      screen.getByRole("region", { name: "Source removal impact" }),
    ).toHaveTextContent("Affected records: unavailable");
    expect(
      screen.getByRole("button", { name: "Approve change" }),
    ).toBeDisabled();
  });
  it.each([true, false])(
    "retries the current preview and approves removal of the last source (published: %s)",
    async (published) => {
      let impact = "unavailable";
      const approve = vi.fn();
      adapter.mockImplementation(async (config: InternalAxiosRequestConfig) => {
        if (config.url?.endsWith("/schema")) {
          if (published)
            return response(config, 200, {
              schema_version: 1,
              fields: [initialField],
            });
          throw new AxiosError(
            "Not published",
            undefined,
            config,
            undefined,
            response(config, 404, {}),
          );
        }
        if (config.url?.endsWith("/analyses/draft")) {
          const draft = successfulDraft(2);
          return response(config, 200, {
            ...draft,
            candidate: {
              ...draft.candidate,
              source_rules: [],
              excluded_project_source_ids: ["source"],
            },
            sources: [],
            source_removal_preview: {
              revision: impact === "stale" ? 1 : 2,
              removal_only: true,
              sources: [
                {
                  project_source_id: "source",
                  status: impact === "unavailable" ? "UNAVAILABLE" : "READY",
                  record_count: impact === "unavailable" ? null : 0,
                },
              ],
            },
          });
        }
        if (config.url?.endsWith("/approve")) {
          approve(JSON.parse(String(config.data)));
          return response(config, 202, { job_id: "remove-last-source" });
        }
        expect(config.url).toBe("/control/v1/projects/project");
        return response(config, 200, {
          project_id: "project",
          name: "Notices",
          purpose: "Collect notices",
          status: "AWAITING_APPROVAL",
          email_enabled: false,
          current_analysis_id: "draft",
          current_job_id: null,
          sources: [source],
        });
      });
      render(
        <QueryProvider>
          <AnalysisReviewFixture projectId="project" analysisId="draft" />
        </QueryProvider>,
      );
      await screen.findByRole("heading", {
        name: "Edit collection settings",
      });
      await advanceToReviewStep(5);
      expect(
        screen.getByRole("button", { name: "Approve change" }),
      ).toBeDisabled();

      impact = "stale";
      fireEvent.click(
        screen.getByRole("button", { name: "Retry impact check" }),
      );
      await screen.findByText("Affected records: unavailable");
      expect(approve).not.toHaveBeenCalled();

      impact = "ready";
      fireEvent.click(
        screen.getByRole("button", { name: "Retry impact check" }),
      );
      await screen.findByText("Affected records: 0");
      const approveButton = screen.getByRole("button", {
        name: "Approve change",
      });
      expect(approveButton).toBeEnabled();
      fireEvent.click(approveButton);
      const dialog = screen.getByRole("alertdialog", {
        name: "Approve this draft?",
      });
      fireEvent.click(within(dialog).getByRole("button", { name: "Approve" }));
      await screen.findByRole("heading", { name: "Approval received" });
      expect(approve).toHaveBeenCalledExactlyOnceWith({
        candidate_revision: 2,
      });
    },
  );

  it("lets the reviewer exclude a confirmed draft-only addition and approve after reopening", async () => {
    const newUrl = "https://example.test/new";
    let revision = 1;
    const approve = vi.fn();
    const patch = vi.fn();
    adapter.mockImplementation(async (config: InternalAxiosRequestConfig) => {
      const { url, method } = config;
      if (url?.endsWith("/sources") && method === "post") {
        revision = 2;
        return response(config, 201, {
          analysis_id: "draft",
          project_source_id: "failed-source",
          candidate_revision: 2,
          job_id: "addition-job",
        });
      }
      if (url?.endsWith("/addition-job")) {
        return response(config, 200, {
          job_id: "addition-job",
          status: "FAILED",
        });
      }
      if (url?.endsWith("/candidate") && method === "patch") {
        patch(JSON.parse(String(config.data)));
        revision = 3;
        return response(config, 200, {
          analysis_id: "draft",
          candidate_revision: 3,
          validation_status: "PASSED",
        });
      }
      if (url?.endsWith("/approve")) {
        approve(JSON.parse(String(config.data)));
        return response(config, 202, { job_id: "approved-change" });
      }
      if (url?.endsWith("/schema")) {
        return response(config, 200, {
          schema_version: 1,
          fields: [initialField],
        });
      }
      if (url?.endsWith("/analyses/draft")) {
        const draft = successfulDraft(revision);
        return response(config, 200, {
          ...draft,
          sources: revision === 1 ? draft.sources.slice(0, 1) : draft.sources,
          candidate: {
            ...draft.candidate,
            excluded_project_source_ids:
              revision === 3 ? ["failed-source"] : [],
          },
        });
      }
      expect(url).toBe("/control/v1/projects/project");
      return response(config, 200, {
        project_id: "project",
        name: "Notices",
        purpose: "Collect notices",
        status: "AWAITING_APPROVAL",
        email_enabled: false,
        current_analysis_id: "draft",
        current_job_id: null,
        sources: [
          source,
          ...(revision > 1
            ? [
                {
                  ...source,
                  project_source_id: "failed-source",
                  list_url: newUrl,
                  status: "FAILED",
                },
              ]
            : []),
        ],
      });
    });
    function openReview() {
      return render(
        <QueryProvider>
          <AnalysisReviewFixture projectId="project" analysisId="draft" />
        </QueryProvider>,
      );
    }

    const initial = openReview();
    const details = await screen.findByRole("button", {
      name: "View details for https://example.test/list",
    });
    fireEvent.click(details);
    const detailDrawer = screen.getByRole("dialog", { name: "Source details" });
    expect(within(detailDrawer).getByText("Complete")).toBeVisible();
    fireEvent.click(
      within(detailDrawer).getByRole("button", { name: "Close" }),
    );
    fireEvent.click(
      await screen.findByRole("button", { name: "+ Add source" }),
    );
    fireEvent.change(await screen.findByLabelText("Public list page URL"), {
      target: { value: newUrl },
    });
    fireEvent.click(screen.getByRole("button", { name: "Add to draft" }));
    const exclude = await screen.findByRole("button", {
      name: "Exclude source",
    });
    await waitFor(() => expect(exclude).toBeEnabled());
    fireEvent.click(exclude);
    await screen.findByText("Draft saved.");
    expect(patch).toHaveBeenCalledExactlyOnceWith({
      expected_revision: 2,
      excluded_project_source_ids: ["failed-source"],
    });
    initial.unmount();

    openReview();
    await advanceToReviewStep(5);
    const approveButton = screen.getByRole("button", {
      name: "Approve change",
    });
    await waitFor(() => expect(approveButton).toBeEnabled());
    expect(
      screen.queryByRole("region", { name: "Source removal impact" }),
    ).not.toBeInTheDocument();
    fireEvent.click(approveButton);
    fireEvent.click(
      within(await screen.findByRole("alertdialog")).getByRole("button", {
        name: "Approve",
      }),
    );
    await screen.findByRole("heading", { name: "Approval received" });
    expect(approve).toHaveBeenCalledExactlyOnceWith({ candidate_revision: 3 });
  });

  it("opens all operating draft steps before the first API publication without allowing an unvalidated approval", async () => {
    adapter.mockImplementation(async (config: InternalAxiosRequestConfig) => {
      if (config.url?.endsWith("/schema"))
        return response(config, 200, { schema_version: null, fields: [] });
      if (config.url?.endsWith("/analyses/draft"))
        return response(config, 200, {
          ...successfulDraft(1),
          mode: "source_attachment",
          validation_status: "PENDING",
        });
      return response(config, 200, {
        project_id: "project",
        name: "Notices",
        purpose: "Collect notices",
        status: "AWAITING_APPROVAL",
        email_enabled: false,
        current_analysis_id: "draft",
        current_job_id: null,
        sources: [source],
      });
    });
    render(
      <QueryProvider>
        <AnalysisReviewFixture projectId="project" analysisId="draft" />
      </QueryProvider>,
    );
    expect(
      await screen.findByRole("heading", { name: "Edit collection settings" }),
    ).toBeVisible();
    const nav = within(
      screen.getByRole("navigation", { name: "Review steps" }),
    );
    expect(nav.getByRole("button", { name: "4 Samples" })).toBeEnabled();
    fireEvent.click(nav.getByRole("button", { name: "5 Review & approve" }));
    expect(
      screen.getByRole("button", { name: "Approve change" }),
    ).toBeDisabled();
    fireEvent.click(nav.getByRole("button", { name: "1 Sources" }));
    expect(screen.getByRole("button", { name: "+ Add source" })).toBeVisible();
  });

  it("holds approval when an excluded source is missing from the project summary", async () => {
    const approval = vi.fn();
    adapter.mockImplementation(async (config: InternalAxiosRequestConfig) => {
      if (config.url?.endsWith("/approve")) approval();
      if (config.url?.endsWith("/schema")) {
        return response(config, 200, {
          schema_version: 1,
          fields: [initialField],
        });
      }
      if (config.url?.endsWith("/analyses/draft")) {
        const draft = successfulDraft(3);
        return response(config, 200, {
          ...draft,
          candidate: {
            ...draft.candidate,
            excluded_project_source_ids: ["failed-source"],
          },
        });
      }
      return response(config, 200, {
        project_id: "project",
        name: "Notices",
        purpose: "Collect notices",
        status: "AWAITING_APPROVAL",
        email_enabled: false,
        current_analysis_id: "draft",
        current_job_id: null,
        sources: [source],
      });
    });
    render(
      <QueryProvider>
        <AnalysisReviewFixture projectId="project" analysisId="draft" />
      </QueryProvider>,
    );
    await screen.findByRole("heading", { name: "Edit collection settings" });
    fireEvent.click(
      screen.getByRole("button", {
        name: "View details for https://example.test/list",
      }),
    );
    const details = screen.getByRole("dialog", { name: "Source details" });
    expect(within(details).getByText("Complete")).toBeVisible();
    fireEvent.click(within(details).getByRole("button", { name: "Close" }));
    const approveStep = screen.getByRole("button", {
      name: "5 Review & approve",
    });
    expect(approveStep).toBeEnabled();
    fireEvent.click(approveStep);
    const impact = screen.getByRole("region", {
      name: "Source removal impact",
    });
    expect(impact).toHaveTextContent("failed-source");
    expect(impact).toHaveTextContent("Affected records: unavailable");
    expect(
      screen.getByRole("button", { name: "Approve change" }),
    ).toBeDisabled();
    expect(approval).not.toHaveBeenCalled();
  });

  it("blocks approval after reopening with a pending retry and recovers an unavailable job status", async () => {
    let status: "RUNNING" | "unavailable" | "SUCCEEDED" = "RUNNING";
    const reads = vi.fn();
    const approval = vi.fn();
    const project = {
      project_id: "project",
      name: "Notices",
      purpose: "Collect notices",
      status: "AWAITING_APPROVAL",
      email_enabled: false,
      current_analysis_id: "draft",
      current_job_id: null,
      sources: [source],
    };
    adapter.mockImplementation(async (config: InternalAxiosRequestConfig) => {
      if (config.url?.endsWith("/sources/failed-source/retry"))
        return response(config, 202, { job_id: "retry-other" });
      if (config.url?.endsWith("/jobs/retry-other")) {
        reads();
        if (status === "unavailable") {
          throw new AxiosError(
            "Unavailable",
            "ERR_BAD_REQUEST",
            config,
            null,
            response(config, 503, {
              error: {
                code: "TEMPORARY",
                message: "Unavailable",
                details: {},
                retryable: false,
              },
            }),
          );
        }
        return response(config, 200, { job_id: "retry-other", status });
      }
      if (config.url?.endsWith("/approve")) approval();
      if (config.url?.endsWith("/schema"))
        return response(config, 200, {
          schema_version: 1,
          fields: [initialField],
        });
      if (config.url?.endsWith("/analyses/draft"))
        return response(
          config,
          200,
          successfulDraft(status === "SUCCEEDED" ? 2 : 1),
        );
      return response(config, 200, project);
    });
    function open() {
      return render(
        <QueryProvider>
          <AnalysisReviewFixture projectId="project" analysisId="draft" />
        </QueryProvider>,
      );
    }
    const first = open();
    fireEvent.click(
      await screen.findByRole("button", { name: "Retry source" }),
    );
    expect(await screen.findByText("RUNNING")).toBeVisible();
    expect(screen.getByRole("button", { name: "Retry source" })).toBeDisabled();
    first.unmount();
    status = "unavailable";
    const resumed = open();
    expect(await screen.findByText("Retry status unavailable")).toBeVisible();
    await advanceToReviewStep(5);
    expect(
      screen.getByRole("button", { name: "Approve change" }),
    ).toBeDisabled();
    expect(approval).not.toHaveBeenCalled();
    fireEvent.click(screen.getByRole("button", { name: "1 Sources" }));
    status = "SUCCEEDED";
    fireEvent.click(
      screen.getByRole("button", { name: "Refresh source status" }),
    );
    await screen.findByText(/Draft · Revision 2/);
    await advanceToReviewStep(5);
    await waitFor(() =>
      expect(
        screen.getByRole("button", { name: "Approve change" }),
      ).toBeEnabled(),
    );
    resumed.unmount();
    open();
    await advanceToReviewStep(5);
    await waitFor(() =>
      expect(
        screen.getByRole("button", { name: "Approve change" }),
      ).toBeEnabled(),
    );
    expect(reads).toHaveBeenCalledTimes(3);
  });

  it.each(["SUCCEEDED", "FAILED"] as const)(
    "reconciles a %s retry with the candidate revision before approval",
    async (outcome) => {
      let revision = 1;
      let validating = false;
      const draftReads = vi.fn();
      const approve = vi.fn();
      adapter.mockImplementation(async (config: InternalAxiosRequestConfig) => {
        if (config.url?.endsWith("/sources/failed-source/retry"))
          return response(config, 202, { job_id: "retry-job" });
        if (config.url?.endsWith("/jobs/retry-job"))
          return response(config, 200, {
            job_id: "retry-job",
            status: outcome,
          });
        if (config.url?.endsWith("/approve")) {
          approve(JSON.parse(String(config.data)));
          return response(config, 202, { job_id: "approval-job" });
        }
        if (config.url?.endsWith("/schema"))
          return response(config, 200, {
            schema_version: 1,
            fields: [initialField],
          });
        if (config.url?.endsWith("/analyses/draft")) {
          draftReads(revision);
          const draft = successfulDraft(revision);
          return response(config, 200, {
            ...draft,
            validation_status: validating ? "PENDING" : "PASSED",
            sources: draft.sources.map((item) =>
              item.project_source_id === "failed-source" && revision === 2
                ? {
                    ...item,
                    status: "SUCCEEDED",
                    validation_revision: 2,
                    error: null,
                  }
                : item,
            ),
          });
        }
        return response(config, 200, {
          project_id: "project",
          name: "Notices",
          purpose: "Collect notices",
          status: "AWAITING_APPROVAL",
          email_enabled: false,
          current_analysis_id: "draft",
          current_job_id: null,
          sources: [source],
        });
      });
      const cache = new QueryClient({
        defaultOptions: { queries: { retry: false } },
      });
      render(
        <QueryClientProvider client={cache}>
          <AnalysisReviewFixture projectId="project" analysisId="draft" />
        </QueryClientProvider>,
      );
      const reloadDraft = () =>
        act(() =>
          cache.refetchQueries({
            queryKey: ["projects", "project", "analysis", "draft"],
            exact: true,
          }),
        );
      fireEvent.click(
        await screen.findByRole("button", { name: "Retry source" }),
      );
      await advanceToReviewStep(5);
      const buttonName = "Approve change";
      if (outcome === "SUCCEEDED") {
        await waitFor(() =>
          expect(draftReads.mock.calls.length).toBeGreaterThan(1),
        );
        expect(screen.getByText(/Draft · Revision 1 · Checking/)).toBeVisible();
        expect(screen.getByRole("button", { name: buttonName })).toBeDisabled();
        expect(approve).not.toHaveBeenCalled();

        revision = 2;
        validating = true;
        await reloadDraft();
        expect(
          await screen.findByText(/Draft · Revision 2 · Checking/),
        ).toBeVisible();
        expect(screen.getByRole("button", { name: buttonName })).toBeDisabled();
        validating = false;
        await reloadDraft();
      }
      await waitFor(() =>
        expect(screen.getByRole("button", { name: buttonName })).toBeEnabled(),
      );
      if (outcome === "FAILED") {
        fireEvent.click(screen.getByRole("button", { name: "1 Sources" }));
        expect(
          screen.getByRole("button", { name: "Retry source" }),
        ).toBeEnabled();
      }
    },
  );

  it("checks the current draft before approval and resumes the project task when the draft has already moved on", async () => {
    let applying = false;
    const approval = vi.fn();
    adapter.mockImplementation(async (config: InternalAxiosRequestConfig) => {
      if (config.url?.endsWith("/approve")) {
        approval();
        return response(config, 202, { job_id: "apply-job" });
      }
      if (config.url?.endsWith("/schema"))
        return response(config, 200, {
          schema_version: 1,
          fields: [initialField],
        });
      if (config.url?.endsWith("/analyses/draft"))
        return response(config, 200, successfulDraft(1));
      return response(config, 200, {
        project_id: "project",
        name: "Notices",
        purpose: "Collect notices",
        status: applying ? "APPLYING" : "AWAITING_APPROVAL",
        email_enabled: false,
        current_analysis_id: applying ? null : "draft",
        current_job_id: applying ? "apply-job" : null,
        sources: [source],
      });
    });
    const open = () =>
      render(
        <QueryProvider>
          <AnalysisReviewFixture projectId="project" analysisId="draft" />
        </QueryProvider>,
      );
    const view = open();
    await advanceToReviewStep(5);
    const approve = screen.getByRole("button", { name: "Approve change" });
    await waitFor(() => expect(approve).toBeEnabled());
    fireEvent.click(approve);
    const dialog = await screen.findByRole("alertdialog");
    applying = true;
    fireEvent.click(within(dialog).getByRole("button", { name: "Approve" }));
    expect(
      await screen.findByRole("heading", { name: "Draft editing closed" }),
    ).toBeVisible();
    expect(
      screen.getByRole("link", { name: "View current task" }),
    ).toHaveAttribute("href", "/projects/project?job=apply-job");
    expect(approval).not.toHaveBeenCalled();
    view.unmount();
    open();
    expect(
      await screen.findByRole("link", { name: "View current task" }),
    ).toBeVisible();
    expect(
      screen.queryByRole("button", { name: "Approve change" }),
    ).not.toBeInTheDocument();
  });

  it("retains the API version for display edits and advances when a field becomes required", async () => {
    let structureChanges = false;
    adapter.mockImplementation(async (config: InternalAxiosRequestConfig) => {
      if (config.url?.endsWith("/schema"))
        return response(config, 200, {
          schema_version: 1,
          fields: [initialField],
        });
      if (config.url?.endsWith("/analyses/draft")) {
        const draft = successfulDraft(1);
        return response(config, 200, {
          ...draft,
          candidate: {
            ...draft.candidate,
            fields: [
              {
                ...initialField,
                display_name: "Notice title",
                description: "Title of the notice",
                display_order: 1,
                nullable: !structureChanges,
              },
            ],
          },
        });
      }
      return response(config, 200, {
        project_id: "project",
        name: "Notices",
        purpose: "Collect notices",
        status: "AWAITING_APPROVAL",
        email_enabled: false,
        current_analysis_id: "draft",
        current_job_id: null,
        sources: [source],
      });
    });
    async function openReview() {
      const view = render(
        <QueryProvider>
          <AnalysisReviewFixture projectId="project" analysisId="draft" />
        </QueryProvider>,
      );
      await advanceToReviewStep(5);
      return view;
    }
    const view = await openReview();
    expect(await screen.findByText("v1 retained")).toBeVisible();
    expect(screen.getByText("Title · Display name")).toBeVisible();
    expect(screen.getByText("Title · Description")).toBeVisible();
    expect(screen.getByText("Title · Order")).toBeVisible();
    expect(
      screen.queryByText(/previous API version ends/),
    ).not.toBeInTheDocument();
    view.unmount();

    structureChanges = true;
    await openReview();
    expect(await screen.findByText("v2 after successful switch")).toBeVisible();
    expect(screen.getByText("title · string · Required")).toBeVisible();
    expect(screen.getByText(/previous API version ends/)).toBeVisible();
  });

  it.each([
    { resource: "draft", retryable: true },
    { resource: "draft", retryable: false },
    { resource: "project", retryable: false },
  ])(
    "preserves edits and pauses writes after a $resource lookup returns 503 (retryable=$retryable)",
    async ({ resource, retryable }) => {
      let unavailable = false;
      let revision = 1;
      const saveDraft = vi.fn();
      const approveDraft = vi.fn();
      adapter.mockImplementation(async (config: InternalAxiosRequestConfig) => {
        if (config.url?.endsWith("/approve")) {
          approveDraft(JSON.parse(String(config.data)));
          return response(config, 202, { job_id: "accepted" });
        }
        if (config.url?.endsWith("/candidate")) {
          saveDraft(JSON.parse(String(config.data)));
          revision = 2;
          return response(config, 200, {
            analysis_id: "draft",
            candidate_revision: revision,
            validation_status: "PASSED",
          });
        }
        if (config.url?.endsWith("/schema")) {
          return response(config, 200, {
            schema_version: 1,
            fields: [initialField],
          });
        }
        if (
          unavailable &&
          ((resource === "draft" && config.url?.endsWith("/analyses/draft")) ||
            (resource === "project" &&
              config.url === "/control/v1/projects/project"))
        ) {
          throw new AxiosError(
            "Samples unavailable",
            "ERR_BAD_RESPONSE",
            config,
            null,
            response(config, 503, {
              error: {
                code: "SAMPLE_UNAVAILABLE",
                message: "Samples unavailable",
                details: {},
                retryable,
              },
            }),
          );
        }
        if (config.url?.endsWith("/analyses/draft")) {
          return response(config, 200, successfulDraft(revision));
        }
        return response(config, 200, {
          project_id: "project",
          name: "Notices",
          purpose: "Collect notices",
          status: "AWAITING_APPROVAL",
          email_enabled: false,
          current_analysis_id: "draft",
          current_job_id: null,
          sources: [source],
        });
      });
      const client = new QueryClient({
        defaultOptions: { queries: { retry: false } },
      });
      render(
        <QueryClientProvider client={client}>
          <AnalysisReviewFixture projectId="project" analysisId="draft" />
        </QueryClientProvider>,
      );
      const refresh = () =>
        act(() =>
          client.refetchQueries({
            queryKey:
              resource === "draft"
                ? ["projects", "project", "analysis", "draft"]
                : ["projects", "project", "detail"],
            exact: true,
          }),
        );
      const reloadLabel =
        resource === "draft" ? "Reload draft" : "Reload project";
      await advanceToReviewStep(2);
      fireEvent.click(screen.getByRole("button", { name: "Edit Title" }));
      const editor = await screen.findByRole("dialog", {
        name: "Edit common field",
      });
      const displayName = within(editor).getByLabelText("Display name");
      fireEvent.change(displayName, { target: { value: "Notice title" } });

      unavailable = true;
      await refresh();
      const reloadEditorDraft = await within(editor).findByRole("button", {
        name: reloadLabel,
      });
      expect(screen.getByRole("dialog", { name: "Edit common field" })).toBe(
        editor,
      );
      expect(displayName).toHaveValue("Notice title");
      const save = within(editor).getByRole("button", { name: "Save draft" });
      expect(save).toBeDisabled();
      fireEvent.click(save);
      expect(saveDraft).not.toHaveBeenCalled();
      unavailable = false;
      fireEvent.click(reloadEditorDraft);
      await waitFor(() => expect(save).toBeEnabled());
      expect(displayName).toHaveValue("Notice title");
      fireEvent.click(save);
      await screen.findByText(/Draft · Revision 2/);
      expect(saveDraft).toHaveBeenCalledExactlyOnceWith({
        expected_revision: 1,
        fields: [{ field_id: "title", display_name: "Notice title" }],
      });

      await advanceToReviewStep(5);
      fireEvent.click(screen.getByRole("button", { name: "Approve change" }));
      const dialog = await screen.findByRole("alertdialog");
      unavailable = true;
      await refresh();
      const reloadApprovalDraft = await within(dialog).findByRole("button", {
        name: reloadLabel,
      });
      const approve = within(dialog).getByRole("button", { name: "Approve" });
      expect(approve).toBeDisabled();
      fireEvent.click(approve);
      expect(approveDraft).not.toHaveBeenCalled();
      unavailable = false;
      fireEvent.click(reloadApprovalDraft);
      await waitFor(() => expect(approve).toBeEnabled());
      fireEvent.click(approve);
      await screen.findByRole("heading", { name: "Approval received" });
      expect(approveDraft).toHaveBeenCalledExactlyOnceWith({
        candidate_revision: 2,
      });
    },
  );

  it("requires a new confirmation if the draft revision changes while the dialog is open", async () => {
    const writes = vi.fn();
    adapter.mockImplementation(async (config: InternalAxiosRequestConfig) => {
      if (config.url?.endsWith("/approve")) {
        writes(JSON.parse(String(config.data)));
        return response(config, 202, { job_id: "accepted" });
      }
      if (config.url?.endsWith("/schema"))
        return response(config, 200, {
          schema_version: 1,
          fields: [initialField],
        });
      if (config.url?.endsWith("/analyses/draft"))
        return response(config, 200, successfulDraft(1));
      return response(config, 200, {
        project_id: "project",
        name: "Notices",
        purpose: "Collect notices",
        status: "AWAITING_APPROVAL",
        email_enabled: false,
        current_analysis_id: "draft",
        current_job_id: null,
        sources: [source],
      });
    });
    const client = new QueryClient();
    render(
      <QueryClientProvider client={client}>
        <AnalysisReviewFixture projectId="project" analysisId="draft" />
      </QueryClientProvider>,
    );
    await advanceToReviewStep(5);
    const approve = screen.getByRole("button", { name: "Approve change" });
    await waitFor(() => expect(approve).toBeEnabled());
    fireEvent.click(approve);
    const previouslyConfirmed = await screen.findByRole("alertdialog");
    expect(
      within(previouslyConfirmed).getByText(/Validated revision 1/),
    ).toBeVisible();
    const key = ["projects", "project", "analysis", "draft"];
    await act(async () => {
      client.setQueryData<AnalysisSnapshot>(
        key,
        (latest) =>
          latest && {
            ...latest,
            candidate_revision: 2,
            sources: latest.sources.map((result) => ({
              ...result,
              validation_revision: result.validation_revision === 1 ? 2 : null,
            })),
          },
      );
    });
    expect(
      await within(previouslyConfirmed).findByRole("alert"),
    ).toHaveTextContent(/revision changed/);
    expect(
      within(previouslyConfirmed).getByRole("button", { name: "Approve" }),
    ).toBeDisabled();
    expect(writes).not.toHaveBeenCalled();
    fireEvent.click(
      within(previouslyConfirmed).getByRole("button", {
        name: "Keep reviewing",
      }),
    );
    expect(previouslyConfirmed).not.toHaveAttribute("open");
    expect(previouslyConfirmed.querySelector("h2")).toHaveTextContent(
      "Approve this draft?",
    );
    expect(previouslyConfirmed).toHaveTextContent(/Validated revision 1/);
    fireEvent.click(approve);
    const current = await screen.findByRole("alertdialog");
    expect(within(current).getByText(/Validated revision 2/)).toBeVisible();
    fireEvent.click(within(current).getByRole("button", { name: "Approve" }));
    await screen.findByRole("heading", { name: "Approval received" });
    expect(writes).toHaveBeenCalledExactlyOnceWith({ candidate_revision: 2 });
  });

  it("summarizes revised field mappings and holds approval until the previous change finishes", async () => {
    let held = true;
    const fieldSelector = ".different-title";
    adapter.mockImplementation(async (config: InternalAxiosRequestConfig) => {
      if (config.url?.endsWith("/schema"))
        return response(config, 200, {
          schema_version: 1,
          fields: [initialField],
        });
      if (config.url?.endsWith("/analyses/draft")) {
        const current = successfulDraft(3);
        return response(config, 200, {
          ...current,
          rule_changes: {
            revision: 3,
            entries: [
              {
                project_source_id: "source",
                field_id: "title",
                kind: "UPDATED",
              },
            ],
          },
          approval_block: held ? { code: "PREVIOUS_CHANGE_PENDING" } : null,
          candidate: {
            ...current.candidate,
            source_rules: [
              {
                ...draftRule,
                field_connectors: [
                  { ...draftRule.field_connectors[0], selector: fieldSelector },
                ],
              },
            ],
          },
        });
      }
      return response(config, 200, {
        project_id: "project",
        name: "Reports",
        email_enabled: false,
        purpose: "Track reports",
        status: "ACTIVE",
        current_analysis_id: "draft",
        current_job_id: null,
        sources: [source],
      });
    });
    render(
      <QueryProvider>
        <AnalysisReviewFixture projectId="project" analysisId="draft" />
      </QueryProvider>,
    );
    await advanceToReviewStep(5);
    const summary = await screen.findByRole("region", {
      name: "Collection rule changes",
    });
    expect(summary).toHaveTextContent(
      "https://example.test/list · Title · Updated",
    );
    expect(
      screen.getByRole("button", { name: "Approve change" }),
    ).toBeDisabled();
    expect(
      screen.getByText(
        /Approval is on hold while the previous change finishes/,
      ),
    ).toBeVisible();
    fireEvent.click(
      within(summary).getByRole("button", { name: "View collection rules" }),
    );
    expect(screen.getByText(fieldSelector)).toBeVisible();
    held = false;
    await advanceToReviewStep(5);
    await waitFor(
      () =>
        expect(
          screen.getByRole("button", { name: "Approve change" }),
        ).toBeEnabled(),
      { timeout: 4000 },
    );
  });
  it.each([
    { revision: 2, sourceVerified: true, canApprove: true },
    { revision: 2, sourceVerified: false, canApprove: false },
  ])(
    "uses current source validation to reconcile a missing retry (verified=$sourceVerified)",
    async ({ revision, sourceVerified, canApprove }) => {
      const project = {
        project_id: "project",
        name: "Notices",
        purpose: "Collect notices",
        status: "AWAITING_APPROVAL",
        email_enabled: false,
        current_analysis_id: "draft",
        current_job_id: null,
        sources: [source],
      };
      let accepted = false;
      let jobReads = 0;
      adapter.mockImplementation(async (config: InternalAxiosRequestConfig) => {
        if (config.url?.endsWith("/schema"))
          return response(config, 200, {
            schema_version: 1,
            fields: [initialField],
          });
        if (config.url?.endsWith("/sources/failed-source/retry")) {
          accepted = true;
          return response(config, 202, { job_id: "missing-retry" });
        }
        if (config.url?.endsWith("/jobs/missing-retry")) {
          jobReads++;
          throw new AxiosError(
            "Not found",
            "ERR_BAD_REQUEST",
            config,
            null,
            response(config, 404, {}),
          );
        }
        if (config.url?.endsWith("/analyses/draft")) {
          const draft = successfulDraft(accepted ? revision : 1);
          if (accepted && sourceVerified) {
            draft.sources = draft.sources.map((entry) =>
              entry.project_source_id === "failed-source"
                ? {
                    ...entry,
                    status: "SUCCEEDED",
                    validation_revision: revision,
                    sample_revision: revision,
                    error: null,
                  }
                : entry,
            );
          }
          return response(config, 200, draft);
        }
        return response(config, 200, project);
      });
      const open = () =>
        render(
          <QueryProvider>
            <AnalysisReviewFixture projectId="project" analysisId="draft" />
          </QueryProvider>,
        );
      const first = open();
      fireEvent.click(
        await screen.findByRole("button", { name: "Retry source" }),
      );
      await screen.findByText(/Draft · Revision 2/);
      await waitFor(() => expect(jobReads).toBeGreaterThan(0));
      first.unmount();
      open();
      await screen.findByText(/Draft · Revision 2/);
      await advanceToReviewStep(5);
      const approve = screen.getByRole("button", { name: "Approve change" });
      if (canApprove) await waitFor(() => expect(approve).toBeEnabled());
      else expect(approve).toBeDisabled();
      expect(
        screen.getByRole("button", { name: "Cancel draft" }),
      ).toBeEnabled();
    },
  );
  it("compares live and draft sample keys when sources and the public schema change", async () => {
    let structureChanges = false;
    const addedRule = {
      ...draftRule,
      project_source_id: "added-source",
      navigation: {
        ...draftRule.navigation,
        list_url: "https://example.test/added",
      },
    };
    adapter.mockImplementation(async (config: InternalAxiosRequestConfig) => {
      if (config.url?.endsWith("/v1/records"))
        return response(config, 200, {
          data: [
            { title: "Published title" },
            { title: "Second published title" },
          ],
          meta: { schema_version: 1 },
        });
      if (config.url?.endsWith("/schema"))
        return response(config, 200, {
          schema_version: 1,
          fields: [initialField],
        });
      if (config.url?.endsWith("/analyses/draft")) {
        const draft = successfulDraft(1);
        return response(config, 200, {
          ...draft,
          candidate: {
            ...draft.candidate,
            source_rules: structureChanges
              ? [draftRule, addedRule]
              : [draftRule],
            fields: [
              {
                ...initialField,
                api_name: structureChanges ? "notice_title" : "title",
                display_name: "Notice title",
                description: "Title of the notice",
                display_order: 1,
                nullable: !structureChanges,
              },
            ],
          },
          sources: [
            ...draft.sources.map((item) => ({
              ...item,
              samples: [
                {
                  sample_index: 0,
                  source_url: null,
                  fields: [
                    {
                      field_id: initialField.field_id,
                      status: "SUCCESS",
                      value:
                        item.project_source_id === source.project_source_id
                          ? "Candidate title"
                          : "Excluded title",
                      raw_values: [],
                      match_count: 1,
                      error: null,
                      failure_expires_at: null,
                    },
                  ],
                },
              ],
            })),
            ...(structureChanges
              ? [
                  {
                    ...draft.sources[0],
                    project_source_id: addedRule.project_source_id,
                  },
                ]
              : []),
          ],
        });
      }
      return response(config, 200, {
        project_id: "project",
        name: "Notices",
        purpose: "Collect notices",
        status: "AWAITING_APPROVAL",
        email_enabled: false,
        current_analysis_id: "draft",
        current_job_id: null,
        sources: [source],
      });
    });
    async function openReview() {
      const view = render(
        <QueryProvider>
          <AnalysisReviewFixture projectId="project" analysisId="draft" />
        </QueryProvider>,
      );
      await advanceToReviewStep(5);
      return view;
    }
    const view = await openReview();
    expect(await screen.findByText("v1 retained")).toBeVisible();
    const sources = screen.getByRole("row", {
      name: "Sources 1 connected 1 included",
    });
    expect(sources).toBeVisible();
    expect(screen.getByText("Title · Display name")).toBeVisible();
    expect(screen.getByText("Title · Description")).toBeVisible();
    expect(screen.getByText("Title · Order")).toBeVisible();
    expect(
      screen.queryByText(/previous API version ends/),
    ).not.toBeInTheDocument();
    view.unmount();

    structureChanges = true;
    await openReview();
    expect(await screen.findByText("v2 after successful switch")).toBeVisible();
    expect(
      screen.getByRole("row", {
        name: "Sources 1 connected 2 included · 1 added",
      }),
    ).toBeVisible();
    expect(screen.getByText("notice_title · string · Required")).toBeVisible();
    expect(screen.getByText(/previous API version ends/)).toBeVisible();
    fireEvent.click(
      screen.getByRole("button", { name: "Compare sample responses" }),
    );
    const current = await screen.findByRole("group", {
      name: "Current response samples",
    });
    const draft = screen.getByRole("group", { name: "Draft response samples" });
    expect(within(current).getByText("title", { exact: true })).toBeVisible();
    expect(await within(current).findByText("Published title")).toBeVisible();
    expect(
      within(draft).getByText("notice_title", { exact: true }),
    ).toBeVisible();
    expect(within(draft).getByText("Candidate title")).toBeVisible();
    expect(screen.queryByText("Excluded title")).not.toBeInTheDocument();
    expect(screen.getByText("Automatic matching unavailable")).toBeVisible();
    expect(
      screen.getByRole("heading", { name: "Compare sample responses" }),
    ).toHaveFocus();
    fireEvent.click(
      within(current).getByRole("button", {
        name: "Next sample · Current response",
      }),
    );
    expect(within(current).getByText("Second published title")).toBeVisible();
    expect(within(draft).getByText("Candidate title")).toBeVisible();
    expect(screen.getByRole("button", { name: "Cancel draft" })).toBeVisible();
    fireEvent.click(screen.getByRole("button", { name: /^Review changes$/ }));
    expect(
      screen.getByRole("button", { name: "Compare sample responses" }),
    ).toHaveFocus();
    const approve = screen.getByRole("button", { name: "Approve change" });
    expect(approve).toBeEnabled();
    fireEvent.click(approve);
    const confirmation = await screen.findByRole("alertdialog", {
      name: "Approve schema change?",
    });
    expect(
      within(confirmation).getByRole("button", { name: "Approve" }),
    ).toBeDisabled();
    fireEvent.click(
      within(confirmation).getByRole("checkbox", {
        name: "I understand the data and API impact.",
      }),
    );
    expect(
      within(confirmation).getByRole("button", { name: "Approve" }),
    ).toBeEnabled();
  });

  it("allows initial approval after a failed retry source has been excluded at a newer valid revision", async () => {
    let excluded = false;
    const approvals: unknown[] = [];
    const project = {
      project_id: "project",
      name: "Notices",
      purpose: "Collect notices",
      status: "AWAITING_APPROVAL",
      email_enabled: false,
      current_analysis_id: "draft",
      current_job_id: null,
      sources: [source],
    };
    adapter.mockImplementation(async (config: InternalAxiosRequestConfig) => {
      const path = config.url ?? "";
      if (
        path.endsWith("/schema") ||
        path.endsWith("/jobs/missing-after-exclusion")
      ) {
        throw new AxiosError(
          "Not found",
          "ERR_BAD_REQUEST",
          config,
          null,
          response(config, 404, {}),
        );
      }
      if (path.endsWith("/sources/failed-source/retry")) {
        return response(config, 202, { job_id: "missing-after-exclusion" });
      }
      if (path.endsWith("/analyses/draft/candidate")) {
        expect(JSON.parse(config.data).excluded_project_source_ids).toEqual([
          "failed-source",
        ]);
        excluded = true;
        return response(config, 200, {
          analysis_id: "draft",
          candidate_revision: 2,
          validation_status: "PASSED",
        });
      }
      if (path.endsWith("/analyses/draft/approve")) {
        approvals.push(JSON.parse(config.data));
        return response(config, 202, { job_id: "approved-collection" });
      }
      if (path.endsWith("/analyses/draft")) {
        const draft = successfulDraft(excluded ? 2 : 1);
        draft.candidate.source_rules.push({
          ...draftRule,
          project_source_id: "failed-source",
        });
        return response(config, 200, {
          ...draft,
          mode: "initial",
          candidate: {
            ...draft.candidate,
            excluded_project_source_ids: excluded ? ["failed-source"] : [],
          },
        });
      }
      return response(config, 200, project);
    });
    render(
      <QueryProvider>
        <AnalysisReviewFixture projectId="project" analysisId="draft" />
      </QueryProvider>,
    );
    fireEvent.click(
      await screen.findByRole("button", { name: "Retry source" }),
    );
    await screen.findByText("Retry status unavailable");
    fireEvent.click(screen.getByRole("button", { name: "Exclude source" }));
    await screen.findByText(/Draft · Revision 2/);
    await advanceToReviewStep(5);
    const approve = screen.getByRole("button", {
      name: "Approve & start collection",
    });
    await waitFor(() => expect(approve).toBeEnabled());
    fireEvent.click(approve);
    await screen.findByRole("heading", { name: "Approval received" });
    expect(approvals).toEqual([{ candidate_revision: 2 }]);
  });
});
