import { failure, response } from "../../http.mjs";
import { finishLater, jobSource, newJob, now, setIssue } from "../../timeline.mjs";
import { publishSampleRecords } from "./analysis-samples.mjs";

export const revisionConflict = (draft) =>
  failure(409, "REVISION_CONFLICT", "The draft changed.", {
    current_revision: draft.revision,
  });
export function approve(ctx, project, draft) {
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
