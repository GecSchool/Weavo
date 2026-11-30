import { failure, response } from "../http.mjs";
import { finishLater, newJob } from "../timeline.mjs";
import { missingProject, ownedProject } from "./projects.mjs";
import { title } from "./analysis/analysis-samples.mjs";
import { approve, revisionConflict } from "./analysis/analysis-approval.mjs";
import { defaultRule, saveDraft } from "./analysis/analysis-candidate.mjs";
import { snapshot } from "./analysis/analysis-snapshot.mjs";

export { afterSeed } from "./analysis/analysis-samples.mjs";

const root = "/control/v1/projects/{p}/analyses";
const resource = root + "/{a}";
const missingDraft = () =>
  failure(404, "ANALYSIS_NOT_FOUND", "This analysis is unavailable.");

export function draftFor(ctx, project) {
  const draft = ctx.state.drafts.get(ctx.params.a);
  return draft?.projectId === project.project_id ? draft : undefined;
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
