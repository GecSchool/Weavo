import { failure, response } from "../http.mjs";
import { draftFor } from "./analysis.mjs";
import { defaultRule, validateDraft } from "./analysis/analysis-candidate.mjs";
import {
  missingProject,
  makeSource,
  ownedProject,
  projectBody,
} from "./projects.mjs";
import { finishLater, newJob } from "../timeline.mjs";

const root = "/control/v1/projects/{p}";

export function register({ route }) {
  route("PATCH", root, (ctx) => {
    const project = ownedProject(ctx);
    if (!project) return missingProject();
    if (typeof ctx.body.name === "string") project.name = ctx.body.name;
    if (typeof ctx.body.email_enabled === "boolean")
      project.email_enabled = ctx.body.email_enabled;
    return response(200, projectBody(project));
  });
  route("DELETE", root, (ctx) => {
    const project = ownedProject(ctx);
    if (!project) return missingProject();
    if (ctx.query.get("confirm") !== "true")
      return failure(422, "CONFIRMATION_REQUIRED", "Confirm deletion first.");
    const job = newJob(ctx, project, "PROJECT_DELETE", "RUNNING", []);
    project.status = "DELETING";
    project.deletionAt = Date.now() + 5500;
    project.deleteFails = !!ctx.scenarios.deleteFails;
    return response(202, { job_id: job.job_id });
  });
  function currentDraft(ctx, project, id, revision) {
    const draft = draftFor({ ...ctx, params: { a: id } }, project);
    if (
      !draft ||
      project.current_analysis_id !== draft.id ||
      !draft.candidate
    ) {
      return {
        error: failure(404, "DRAFT_REQUIRED", "Open a change draft first."),
      };
    }
    if (revision !== draft.revision) {
      return {
        error: failure(409, "REVISION_CONFLICT", "The draft changed.", {
          current_revision: draft.revision,
        }),
      };
    }
    return { draft };
  }
  route("POST", root + "/sources", (ctx) => {
    const project = ownedProject(ctx);
    if (!project) return missingProject();
    const { draft, error } = currentDraft(
      ctx,
      project,
      ctx.body.analysis_id,
      ctx.body.expected_revision,
    );
    if (error) return error;
    if (project.sources.some((s) => s.list_url === ctx.body.list_url))
      return failure(
        422,
        "DUPLICATE_SOURCE",
        "This source is already connected.",
      );
    const source = makeSource(ctx.id(), ctx.body.list_url);
    project.sources.push(source);
    draft.sourceIds.push(source.project_source_id);
    draft.additions.push(source.project_source_id);
    draft.candidate.source_rules.push(defaultRule(source));
    draft.revision++;
    const job = newJob(ctx, project, "ANALYSIS", "RUNNING", []);
    validateDraft(ctx, project, draft);
    const attachmentFails = ctx.scenarios.attachmentFailure;
    finishLater(ctx.state, project, 1300, () => {
      job.status = attachmentFails ? "FAILED" : "SUCCEEDED";
      if (job.status === "FAILED") draft.failed.add(source.project_source_id);
    });
    return response(201, {
      project_source_id: source.project_source_id,
      analysis_id: draft.id,
      candidate_revision: draft.revision,
      job_id: job.job_id,
    });
  });
  route("DELETE", root + "/sources/{s}", (ctx) => {
    const project = ownedProject(ctx);
    if (!project) return missingProject();
    const id = ctx.params.s;
    if (!project.sources.some((s) => s.project_source_id === id))
      return failure(404, "SOURCE_NOT_FOUND", "The source is unavailable.");
    const { draft, error } = currentDraft(
      ctx,
      project,
      ctx.query.get("analysis_id"),
      Number(ctx.query.get("expected_revision")),
    );
    if (error) return error;
    if (draft.additions.includes(id)) {
      draft.additions = draft.additions.filter((target) => target !== id);
      draft.sourceIds = draft.sourceIds.filter((target) => target !== id);
      project.sources = project.sources.filter(
        (s) => s.project_source_id !== id,
      );
      draft.candidate.source_rules = draft.candidate.source_rules.filter(
        (s) => s.project_source_id !== id,
      );
    } else if (!draft.removals.includes(id)) {
      draft.removals.push(id);
      draft.candidate.excluded_project_source_ids.push(id);
    }
    draft.revision++;
    draft.validation = "PASSED";
    return response(200, {
      analysis_id: draft.id,
      candidate_revision: draft.revision,
    });
  });
}
