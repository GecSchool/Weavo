import { failure, response } from "../http.mjs";
import { finishLater, jobSource, newJob, now, setIssue } from "../timeline.mjs";
import {
  demoProjectId,
  demoPublishedSourceId,
  makeSource,
  missingProject,
  ownedProject,
} from "./projects.mjs";

export const title = {
  field_id: "3a8f519c-1596-4b9b-8ab0-bdb691b7755a",
  api_name: "title",
  display_name: "Title",
  description: null,
  display_order: 0,
  type: "string",
  nullable: true,
};
export function afterSeed(state) {
  const project = state.projects.get(demoProjectId);
  if (!project) return;
  const [source] = project.sources;
  project.sources.push(
    makeSource(demoPublishedSourceId, "https://example.test/research"),
  );
  for (const item of project.sources)
    Object.assign(item, {
      status: "READY",
      last_success_at: now(),
      list_item_count: 3,
      normal_extracted_record_count: 3,
    });
  project.status = "ACTIVE";
  project.schema = { schema_version: 1, fields: [structuredClone(title)] };
  project.records = ["Public grant", "Research grant", "Community grant"].map(
    (title, index) => ({
      record_id: index + 1,
      source_id: source.project_source_id,
      project_source_id: source.project_source_id,
      source_url: index === 1 ? null : source.list_url + "/" + (index + 1),
      title,
      collected_at: now(),
    }),
  );
}
const root = "/control/v1/projects/{p}/analyses";
const resource = root + "/{a}";
export const defaultRule = (source) => ({
  project_source_id: source.project_source_id,
  connector_revision: 1,
  navigation: {
    list_url: source.list_url,
    initial_actions: [],
    list_access: { method: "HTTP", wait_selector: null },
    item_selector: ".notice",
    pagination: { type: "NONE" },
  },
  field_connectors: [
    {
      field_id: title.field_id,
      location: "LIST",
      selector: ".title",
      extract: { type: "TEXT", attribute: null },
      parser: null,
      detail_navigation: null,
    },
  ],
});
const revisionConflict = (draft) =>
  failure(409, "REVISION_CONFLICT", "The draft changed.", {
    current_revision: draft.revision,
  });
const missingDraft = () =>
  failure(404, "ANALYSIS_NOT_FOUND", "This analysis is unavailable.");

export function draftFor(ctx, project) {
  const draft = ctx.state.drafts.get(ctx.params.a);
  return draft?.projectId === project.project_id ? draft : undefined;
}

function snapshot(draft, scenarios, project) {
  const sampleKinds = scenarios.sampleOutcomes
    ? ["SUCCESS", "ABSENT", "FAILED"]
    : ["SUCCESS"];
  const previous =
    draft.validation === "PENDING" ? draft.revision - 1 : draft.revision;
  return {
    analysis_id: draft.id,
    status: draft.status,
    candidate_revision: draft.revision,
    validation_status: draft.validation,
    recommendation_sample_count: draft.candidate
      ? draft.sourceIds.length - draft.failed.size
      : null,
    candidate: draft.candidate,
    approval_block: scenarios.approvalHold
      ? { code: "PREVIOUS_CHANGE_PENDING" }
      : null,
    source_removal_preview: draft.removals.length
      ? {
          revision: draft.revision,
          removal_only: !draft.additions.length && !draft.structural,
          sources: draft.removals.map((id) => ({
            project_source_id: id,
            status: scenarios.previewUnavailable ? "UNAVAILABLE" : "READY",
            record_count: scenarios.previewUnavailable
              ? null
              : project.records.filter((r) => r.project_source_id === id)
                  .length,
          })),
        }
      : null,
    ...(project.schema
      ? {
          rule_changes: {
            revision: draft.revision,
            entries: draft.ruleChanges,
          },
        }
      : {}),
    sources:
      draft.status === "RUNNING"
        ? []
        : draft.sourceIds.map((id) => {
            const failed = draft.failed.has(id);
            return {
              project_source_id: id,
              status: failed ? "FAILED" : "SUCCEEDED",
              validation_revision: failed ? null : previous,
              sample_revision: failed ? null : previous,
              samples: failed
                ? []
                : sampleKinds.map((kind, index) => ({
                    sample_index: index,
                    source_url: null,
                    fields: (draft.candidate?.fields ?? []).map((field) => {
                      const hasValue =
                        kind === "SUCCESS" && !scenarios.sampleOutcomes;
                      const failed = kind === "FAILED";
                      return {
                        field_id: field.field_id,
                        raw_values: hasValue
                          ? ["Public grant"]
                          : failed
                            ? ["Unparsed input"]
                            : [],
                        match_count: hasValue || failed ? 1 : 0,
                        value: hasValue
                          ? sampleValue(field, "Public grant")
                          : null,
                        status: kind,
                        error: failed
                          ? {
                              code: "EXTRACTION_FAILED",
                              message: "No value could be parsed.",
                              details: {},
                            }
                          : null,
                        failure_expires_at: failed ? now() : null,
                      };
                    }),
                  })),
              error: failed
                ? { code: "EXTRACTION_FAILED", message: "No matching element" }
                : null,
            };
          }),
  };
}

export function validateDraft(ctx, project, draft) {
  draft.validation = "PENDING";
  const revision = draft.revision;
  const validationFails = ctx.scenarios.validationFailure;
  finishLater(ctx.state, project, ctx.scenarios.validationDelay ?? 1100, () => {
    if (project.current_analysis_id === draft.id && draft.revision === revision)
      draft.validation = validationFails ? "FAILED" : "PASSED";
  });
}

function putBy(items, changed, key) {
  const item = items.find((item) => item[key] === changed[key]);
  if (item) Object.assign(item, changed);
  else items.push(changed);
}

function saveDraft(ctx, project, draft) {
  const { body, scenarios } = ctx;
  if (scenarios.forceConflict) {
    draft.revision++;
    scenarios.forceConflict = false;
  }
  if (body.expected_revision !== draft.revision)
    return response(409, {
      code: "REVISION_CONFLICT",
      current_revision: draft.revision,
    });
  if (!draft.candidate)
    return response(422, {
      code: "INVALID_CANDIDATE",
      errors: [{ path: "candidate", message: "The candidate is unavailable." }],
    });
  const rejected = body.source_rules?.some((rule) =>
    rule.field_connectors?.some((field) => field.selector === ".unsupported"),
  );
  if (rejected)
    return response(422, {
      code: "INVALID_CANDIDATE",
      errors: [
        {
          path: "source_rules[0].field_connectors[0].selector",
          message: "선택자를 확인하세요",
        },
      ],
    });
  const candidate = draft.candidate;
  if (body.excluded_project_source_ids)
    candidate.excluded_project_source_ids = body.excluded_project_source_ids;
  for (const field of body.fields ?? []) {
    if (
      candidate.fields.some(
        (f) =>
          f.field_id === field.field_id &&
          ((field.api_name && f.api_name !== field.api_name) ||
            (field.type && f.type !== field.type) ||
            (field.nullable !== undefined && f.nullable !== field.nullable)),
      ) ||
      !candidate.fields.some((f) => f.field_id === field.field_id)
    )
      draft.structural = true;
    putBy(candidate.fields, field, "field_id");
  }
  for (const id of body.delete_field_ids ?? []) {
    draft.structural = true;
    candidate.fields = candidate.fields.filter((f) => f.field_id !== id);
  }
  for (const update of body.source_rules ?? []) {
    const rule = candidate.source_rules.find(
      (r) => r.project_source_id === update.project_source_id,
    );
    if (!rule) continue;
    if (update.navigation) {
      rule.navigation = update.navigation;
      draft.ruleChanges = draft.ruleChanges.filter(
        (r) =>
          r.project_source_id !== rule.project_source_id || r.field_id !== null,
      );
      draft.ruleChanges.push({
        project_source_id: rule.project_source_id,
        field_id: null,
        kind: "UPDATED",
      });
    }
    for (const mapping of update.field_connectors ?? []) {
      putBy(rule.field_connectors, mapping, "field_id");
      draft.ruleChanges = draft.ruleChanges.filter(
        (r) =>
          r.project_source_id !== rule.project_source_id ||
          r.field_id !== mapping.field_id,
      );
      draft.ruleChanges.push({
        project_source_id: rule.project_source_id,
        field_id: mapping.field_id,
        kind: "UPDATED",
      });
    }
  }
  draft.revision++;
  const needsCheck =
    draft.structural ||
    !!(body.source_rules?.length || body.excluded_project_source_ids);
  if (needsCheck) validateDraft(ctx, project, draft);
  else draft.validation = "PASSED";
  return response(needsCheck ? 202 : 200, {
    analysis_id: draft.id,
    candidate_revision: draft.revision,
    validation_status: draft.validation,
  });
}

function sampleValue(field, text) {
  switch (field.type) {
    case "integer":
    case "number":
      return 42;
    case "boolean":
      return true;
    case "date":
      return "2026-11-25";
    case "datetime":
      return now();
    default:
      return text;
  }
}

export function publishSampleRecords(
  project,
  source,
  titles = ["Public grant", "Research grant", "Community grant"],
) {
  let lastId = Math.max(
    0,
    ...project.records.map((record) => record.record_id),
  );
  for (const [index, value] of titles.entries()) {
    project.records.push({
      record_id: ++lastId,
      source_id: source.project_source_id,
      project_source_id: source.project_source_id,
      source_url: index === 1 ? null : source.list_url + "/" + index,
      collected_at: now(),
      ...Object.fromEntries(
        project.schema.fields.map((field) => [
          field.api_name,
          sampleValue(field, value),
        ]),
      ),
    });
  }
}

function approve(ctx, project, draft) {
  if (ctx.body.candidate_revision !== draft.revision)
    return revisionConflict(draft);
  if (ctx.scenarios.approvalHold)
    return failure(409, "PREVIOUS_CHANGE_PENDING", "Previous change pending.");
  const included = draft.sourceIds.filter(
    (id) => !draft.candidate?.excluded_project_source_ids.includes(id),
  );
  if (
    project.current_analysis_id !== draft.id ||
    !draft.candidate ||
    draft.validation !== "PASSED" ||
    (!included.length && !draft.removals.length) ||
    included.some((id) => draft.failed.has(id)) ||
    (draft.removals.length && ctx.scenarios.previewUnavailable)
  ) {
    return failure(
      422,
      "VALIDATION_REQUIRED",
      "The current draft is not ready.",
    );
  }
  const kind = !project.schema
    ? "INITIAL"
    : draft.structural
      ? "SCHEMA_REVISION"
      : draft.removals.length || draft.additions.length
        ? "SOURCE_CHANGE"
        : draft.ruleChanges.length
          ? "CONNECTOR_UPDATE"
          : "SCHEMA_METADATA";
  const sources = project.sources.filter((source) =>
    included.includes(source.project_source_id),
  );
  const job = newJob(
    ctx,
    project,
    "DATASET_APPLY",
    "APPLYING",
    sources.map((s) => jobSource(s, "PREPARING")),
  );
  job.change_result = {
    kind,
    state: "APPLYING",
    active_schema_version: project.schema?.schema_version ?? null,
    deletion_held: false,
  };
  project.current_job_id = job.job_id;
  project.current_analysis_id = null;
  project.status = "APPLYING";
  const oldVersion = project.schema?.schema_version;
  const held = !!ctx.scenarios.applyHeld;
  const partial =
    !!ctx.scenarios.partialApply &&
    kind !== "SCHEMA_REVISION" &&
    (draft.additions.length || (!oldVersion && sources.length > 1));
  const failedSource = partial
    ? (draft.additions[0] ?? sources[0]?.project_source_id)
    : undefined;
  finishLater(ctx.state, project, 1100, () => {
    job.status = "INGESTING";
    job.sources = sources.map((s) => jobSource(s, "INGESTING"));
  });
  finishLater(ctx.state, project, ctx.scenarios.applyDelay ?? 2400, () => {
    if (!held) {
      if (kind === "SCHEMA_REVISION" && oldVersion) {
        project.removedVersions.add(oldVersion);
        project.records = [];
      }
      project.schema = {
        schema_version:
          (oldVersion ?? 0) +
          (!oldVersion || kind === "SCHEMA_REVISION" ? 1 : 0),
        fields: structuredClone(draft.candidate.fields),
      };
      if (!partial) {
        project.sources = project.sources.filter(
          (s) => !draft.removals.includes(s.project_source_id),
        );
        project.records = project.records.filter(
          (r) => !draft.removals.includes(r.project_source_id),
        );
      }
      for (const source of sources) {
        const collected =
          kind === "INITIAL" ||
          kind === "SCHEMA_REVISION" ||
          draft.additions.includes(source.project_source_id);
        if (!collected) continue;
        if (failedSource === source.project_source_id) {
          setIssue(source, "EMPTY_EXTRACTION");
          continue;
        }
        Object.assign(source, {
          status: "READY",
          current_issue: null,
          last_success_at: now(),
          list_item_count: 3,
          normal_extracted_record_count: 3,
        });
        if (
          !project.records.some(
            (r) => r.project_source_id === source.project_source_id,
          )
        ) {
          publishSampleRecords(project, source);
        }
      }
      project.datasetRevision++;
      project.last_success_at = now();
    }
    if (held) {
      for (const source of sources) {
        setIssue(source, "EMPTY_EXTRACTION");
        source.list_item_count = 3;
        source.normal_extracted_record_count = 0;
      }
    }
    job.status = held ? "FAILED" : partial ? "PARTIAL" : "SUCCEEDED";
    job.sources = sources.map((s) =>
      jobSource(
        s,
        s.current_issue ? "FAILED" : "SUCCEEDED",
        s.current_issue
          ? {
              code: s.current_issue.code,
              message: "No result",
              details: {},
              retryable: false,
            }
          : null,
      ),
    );
    job.change_result = {
      kind,
      state: held || partial ? "HELD" : "COMPLETED",
      active_schema_version: project.schema?.schema_version ?? null,
      deletion_held: !!((held || partial) && draft.removals.length),
    };
    project.status = held ? "NEEDS_REVIEW" : "ACTIVE";
    project.current_job_id = null;
  });
  return response(202, { job_id: job.job_id });
}

export function register({ route }) {
  route("POST", root, (ctx) => {
    const project = ownedProject(ctx);
    if (!project) return missingProject();
    if (project.current_analysis_id) {
      const previous = ctx.state.drafts.get(project.current_analysis_id);
      if (
        ctx.body.mode !== previous.mode ||
        (JSON.stringify(ctx.body.project_source_ids) !==
          JSON.stringify(previous.sourceIds) &&
          ctx.body.mode === "initial")
      ) {
        return failure(
          409,
          "ANALYSIS_IN_PROGRESS",
          "An analysis is already in progress.",
        );
      }
      return response(202, {
        analysis_id: previous.id,
        job_id: previous.jobId,
      });
    }
    const draftId = ctx.id();
    const initial = ctx.body.mode === "initial";
    const job = newJob(
      ctx,
      project,
      "ANALYSIS",
      initial ? "RUNNING" : "SUCCEEDED",
      [],
    );
    const sources = project.sources.filter(
      (s) =>
        ctx.body.mode === "source_attachment" ||
        ctx.body.project_source_ids?.includes(s.project_source_id),
    );
    const failed = new Set(
      initial && ctx.scenarios.analysisFailure
        ? sources
            .slice(ctx.scenarios.analysisFailure === "all" ? 0 : 1)
            .map((s) => s.project_source_id)
        : [],
    );
    const draft = {
      id: draftId,
      jobId: job.job_id,
      projectId: project.project_id,
      mode: ctx.body.mode,
      sourceIds: sources.map((s) => s.project_source_id),
      status: initial ? "RUNNING" : "READY",
      validation: initial ? null : "PASSED",
      revision: 1,
      failed,
      candidate: {
        fields: structuredClone(project.schema?.fields ?? [title]),
        source_rules: sources.map(defaultRule),
        excluded_project_source_ids: [],
      },
      additions: [],
      removals: [],
      ruleChanges: [],
      structural: false,
    };
    ctx.state.drafts.set(draftId, draft);
    project.current_analysis_id = draftId;
    project.status = initial ? "ANALYZING" : "AWAITING_APPROVAL";
    if (initial)
      finishLater(
        ctx.state,
        project,
        ctx.scenarios.analysisDelay ?? 1400,
        () => {
          draft.status = failed.size === sources.length ? "FAILED" : "READY";
          draft.validation = "PASSED";
          if (draft.status === "FAILED") draft.candidate = null;
          project.status =
            draft.status === "FAILED" ? "NEEDS_REVIEW" : "AWAITING_APPROVAL";
          job.status =
            draft.status === "FAILED"
              ? "FAILED"
              : failed.size
                ? "PARTIAL"
                : "SUCCEEDED";
        },
      );
    return response(202, { analysis_id: draftId, job_id: job.job_id });
  });
  for (const [method, suffix, handler] of [
    [
      "GET",
      "",
      (ctx, p, draft) => response(200, snapshot(draft, ctx.scenarios, p)),
    ],
    ["PATCH", "/candidate", saveDraft],
    ["POST", "/approve", approve],
    [
      "POST",
      "/cancel",
      (ctx, p, draft) => {
        if (ctx.body.expected_revision !== draft.revision)
          return revisionConflict(draft);
        if (p.current_analysis_id !== draft.id) return missingDraft();
        draft.status = "CANCELLED";
        for (const id of draft.additions)
          p.sources = p.sources.filter((s) => s.project_source_id !== id);
        p.current_analysis_id = null;
        p.status = p.schema ? "ACTIVE" : "DRAFT";
        return response(204);
      },
    ],
    [
      "POST",
      "/sources/{s}/retry",
      (ctx, p, draft) => {
        if (!draft.sourceIds.includes(ctx.params.s)) return missingDraft();
        const job = newJob(ctx, p, "ANALYSIS", "RUNNING", []);
        const retryFails = ctx.scenarios.retryFailure;
        finishLater(ctx.state, p, 1200, () => {
          if (retryFails) {
            job.status = "FAILED";
            return;
          }
          draft.failed.delete(ctx.params.s);
          draft.revision++;
          draft.candidate ??= {
            fields: [structuredClone(title)],
            source_rules: p.sources.map(defaultRule),
            excluded_project_source_ids: [],
          };
          draft.status = "READY";
          draft.validation = "PASSED";
          job.status = "SUCCEEDED";
        });
        return response(202, { job_id: job.job_id });
      },
    ],
  ])
    route(method, resource + suffix, (ctx) => {
      const project = ownedProject(ctx);
      if (!project) return missingProject();
      const draft = draftFor(ctx, project);
      return draft ? handler(ctx, project, draft) : missingDraft();
    });
  route("GET", "/control/v1/projects/{p}/schema", (ctx) => {
    const project = ownedProject(ctx);
    return project?.schema ? response(200, project.schema) : missingProject();
  });
  route("GET", "/control/v1/jobs/{j}", (ctx) => {
    const project = ownedProject({
      ...ctx,
      params: { p: ctx.query.get("project_id") },
    });
    const found = ctx.state.jobs.get(ctx.params.j);
    return project && found?.projectId === project.project_id
      ? response(200, found.job)
      : failure(404, "JOB_NOT_FOUND", "The job is unavailable.");
  });
}
