import { failure, response } from "../http.mjs";

export const demoProjectId = "5ec7577c-2944-47b3-83f4-5a6d6605a801";
export const demoSourceId = "52b1211e-25f2-4b86-a808-b2454ae48704";
export const demoPublishedSourceId = "f03b6365-699c-4883-b6ed-7d187628128e";

export function makeSource(id, url, options = {}) {
  return {
    project_source_id: id,
    list_url: url,
    status: "PENDING",
    last_success_at: null,
    next_scheduled_at: null,
    duration_ms: null,
    list_item_count: null,
    normal_extracted_record_count: null,
    current_issue: null,
    current_recheck: null,
    ...options,
  };
}

export function ownedProject({ state, params, headers }) {
  const project = state.projects.get(params.p);
  const owner = state.authorize?.(headers.authorization);
  return project &&
    project.owner === owner?.user_id &&
    project.status !== "DELETING" &&
    project.status !== "DELETE_FAILED"
    ? project
    : undefined;
}

export const missingProject = () =>
  failure(404, "PROJECT_NOT_FOUND", "The project is unavailable.");

export function projectSummary(project) {
  const {
    project_id,
    name,
    purpose,
    status,
    email_enabled,
    current_analysis_id,
    current_job_id,
    last_success_at,
  } = project;
  if (status === "DELETING" || status === "DELETE_FAILED")
    return { project_id, name, status };
  return {
    project_id,
    name,
    purpose,
    status,
    email_enabled,
    current_analysis_id,
    current_job_id,
    last_success_at,
  };
}

export function projectBody(project) {
  return { ...projectSummary(project), sources: project.sources };
}

function makeProject(id, owner, name, purpose, email_enabled, sources) {
  return {
    project_id: id,
    owner,
    name,
    purpose,
    email_enabled,
    status: "DRAFT",
    current_analysis_id: null,
    current_job_id: null,
    last_success_at: null,
    sources,
    schema: null,
    datasetRevision: 1,
    records: [],
    removedVersions: new Set(),
  };
}

export function seed(state) {
  state.creations = new Map();
  const demo = makeProject(
    demoProjectId,
    "45e6792b-3677-4a65-a3d1-783af0cb0971",
    "Public grants monitor",
    "Collect the titles of public grants",
    false,
    [makeSource(demoSourceId, "https://example.test/grants")],
  );
  state.projects.set(demoProjectId, demo);
}

export function register({ route }) {
  route("GET", "/control/v1/projects", ({ state, headers }) => {
    const owner = state.authorize(headers.authorization);
    return response(200, {
      projects: [...state.projects.values()]
        .filter((p) => p.owner === owner.user_id)
        .map((p) => {
          if (p.status === "DELETING" && p.deletionAt <= Date.now()) {
            if (p.deleteFails) p.status = "DELETE_FAILED";
            else {
              state.projects.delete(p.project_id);
              return undefined;
            }
          }
          return projectSummary(p);
        })
        .filter(Boolean),
    });
  });
  route("POST", "/control/v1/projects", ({ state, headers, body, id }) => {
    const owner = state.authorize(headers.authorization);
    const key = headers["idempotency-key"];
    const input = JSON.stringify(body);
    if (!key)
      return failure(
        400,
        "MISSING_IDEMPOTENCY_KEY",
        "Creation requires a request key.",
      );
    const attempt = owner.user_id + ":" + key;
    const previous = state.creations.get(attempt);
    if (previous) {
      if (input !== previous.input)
        return failure(
          409,
          "IDEMPOTENCY_CONFLICT",
          "The request differs from the completed request.",
        );
      return response(201, { project_id: previous.projectId });
    }
    if (
      !body.name ||
      !body.purpose ||
      !Array.isArray(body.source_urls) ||
      !body.source_urls.length
    ) {
      return failure(
        422,
        "INVALID_PROJECT",
        "Enter project details and at least one source.",
      );
    }
    const projectId = id();
    const project = makeProject(
      projectId,
      owner.user_id,
      body.name,
      body.purpose,
      body.email_enabled,
      body.source_urls.map((url) => makeSource(id(), url)),
    );
    state.creations.set(attempt, { projectId, input });
    state.projects.set(projectId, project);
    return response(201, { project_id: projectId });
  });
  route("GET", "/control/v1/projects/{p}", (ctx) => {
    const project = ownedProject(ctx);
    return project ? response(200, projectBody(project)) : missingProject();
  });
  route("GET", "/control/v1/projects/{p}/sources", (ctx) => {
    const project = ownedProject(ctx);
    return project
      ? response(200, { sources: project.sources })
      : missingProject();
  });
}
