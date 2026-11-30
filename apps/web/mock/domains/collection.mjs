import { publishSampleRecords } from "./analysis/analysis-samples.mjs";
import { failure, response } from "../http.mjs";
import { finishLater, jobSource, newJob, now, setIssue } from "../timeline.mjs";
import { missingProject, ownedProject } from "./projects.mjs";

const projectPath = "/control/v1/projects/{p}";
const sourcePath = projectPath + "/sources/{s}";
const missingSource = () =>
  failure(404, "SOURCE_NOT_FOUND", "The source is unavailable.");

function collect(ctx, project, sources, type) {
  const held = project.current_job_id !== null || !!ctx.scenarios.collectHeld;
  const outcome = ctx.scenarios.collectionOutcome;
  const job = newJob(
    ctx,
    project,
    type,
    held ? "WAITING" : "COLLECTING",
    sources.map((s) => jobSource(s, held ? "WAITING" : "COLLECTING")),
  );
  if (held) {
    const resume = () => {
      if (ctx.scenarios.collectHeld || project.current_job_id) {
        finishLater(ctx.state, project, 400, resume);
        return;
      }
      begin();
    };
    finishLater(ctx.state, project, 400, resume);
  } else {
    begin();
  }

  function begin() {
    project.current_job_id = job.job_id;
    job.status = "COLLECTING";
    job.sources = sources.map((s) => jobSource(s, "COLLECTING"));
    finishLater(ctx.state, project, 1100, () => {
      job.status = outcome === "no-change" ? "NO_CHANGE" : "INGESTING";
      job.sources = sources.map((s) => jobSource(s, "INGESTING"));
    });
    finishLater(ctx.state, project, 2800, () => {
      const errors = {
        "empty-list": "EMPTY_LIST",
        "empty-extraction": "EMPTY_EXTRACTION",
        access: "ACCESS_BLOCKED",
        technical: "TECHNICAL_FAILURE",
        partial: "INGESTION_FAILED",
        navigation: "NAVIGATION_FAILED",
        parsing: "PARSER_FAILED",
      };
      const code = errors[outcome];
      job.sources = sources.map((source, index) => {
        if (code && (outcome !== "partial" || index === 0)) {
          setIssue(source, code);
          source.list_item_count =
            code === "EMPTY_LIST"
              ? 0
              : [
                    "EMPTY_EXTRACTION",
                    "PARSER_FAILED",
                    "INGESTION_FAILED",
                  ].includes(code)
                ? 2
                : null;
          source.normal_extracted_record_count =
            code === "EMPTY_EXTRACTION" ? 0 : null;
          return jobSource(source, "FAILED", {
            code,
            message: "Collection needs review",
            details: {},
            retryable: false,
          });
        }
        source.status = "READY";
        source.current_issue = null;
        source.last_success_at = now();
        const extracted = outcome === "no-change" ? 0 : 1;
        source.list_item_count = 2;
        source.normal_extracted_record_count = extracted;
        if (extracted && project.schema) {
          publishSampleRecords(project, source, [
            "Collection update " + (project.records.length + 1),
          ]);
          project.datasetRevision++;
        }
        return jobSource(
          source,
          outcome === "no-change" ? "NO_CHANGE" : "SUCCEEDED",
        );
      });
      const failures = job.sources.filter(
        (source) => source.status === "FAILED",
      ).length;
      job.status =
        failures === sources.length
          ? "FAILED"
          : failures
            ? "PARTIAL"
            : outcome === "no-change"
              ? "NO_CHANGE"
              : "SUCCEEDED";
      if (project.current_job_id === job.job_id) project.current_job_id = null;
      if (failures !== sources.length) project.last_success_at = now();
    });
  }
  return job;
}

export function register({ route }) {
  for (const path of [projectPath, sourcePath]) {
    route("POST", path + "/collect", (ctx) => {
      const project = ownedProject(ctx);
      if (!project) return missingProject();
      const sources = project.sources.filter(
        (s) =>
          (!ctx.params.s || s.project_source_id === ctx.params.s) &&
          s.status !== "PENDING",
      );
      if (!sources.length) return response(409, { code: "NO_ACTIVE_SOURCES" });
      const job = collect(ctx, project, sources, "MANUAL_COLLECTION");
      return response(202, { job_id: job.job_id, status: "ACCEPTED" });
    });
  }
  route("GET", projectPath + "/jobs", (ctx) => {
    const project = ownedProject(ctx);
    if (!project) return missingProject();
    const source = ctx.query.get("project_source_id");
    if (source && !project.sources.some((s) => s.project_source_id === source))
      return missingSource();
    const jobs = [...ctx.state.jobs.values()]
      .filter((j) => j.projectId === project.project_id)
      .map((j) => j.job)
      .reverse();
    return response(200, {
      jobs: (source && ctx.scenarios.hideSourceHistory
        ? []
        : source
          ? jobs
              .filter(
                (j) =>
                  j.job_type === "MANUAL_COLLECTION" &&
                  j.sources.some((s) => s.project_source_id === source),
              )
              .map((j) => ({
                ...j,
                sources: j.sources.filter(
                  (s) => s.project_source_id === source,
                ),
              }))
          : jobs
      ).slice(0, 5),
    });
  });
  route("POST", sourcePath + "/recheck", (ctx) => {
    const project = ownedProject(ctx);
    if (!project) return missingProject();
    const source = project.sources.find(
      (s) => s.project_source_id === ctx.params.s,
    );
    if (!source) return missingSource();
    if (source.current_recheck) return response(202, source.current_recheck);
    const recheckId = ctx.id();
    const job = newJob(ctx, project, "ANALYSIS", "WAITING", [
      jobSource(source, "WAITING"),
    ]);
    source.current_recheck = { job_id: job.job_id, analysis_id: recheckId };
    ctx.state.drafts.set(recheckId, {
      id: recheckId,
      projectId: project.project_id,
      status: "RUNNING",
      revision: 1,
      validation: null,
      candidate: null,
      adds: [],
      additions: [],
      removals: [],
      ruleChanges: [],
      sourceIds: [source.project_source_id],
      failed: new Set(),
    });
    const recheckFails = ctx.scenarios.recheckFailure;
    if (!ctx.scenarios.recheckHeld)
      finishLater(ctx.state, project, 1800, () => {
        const failed = recheckFails;
        job.status = failed ? "FAILED" : "SUCCEEDED";
        job.sources = [jobSource(source, job.status)];
        const draft = ctx.state.drafts.get(recheckId);
        draft.status = "FAILED";
        draft.failed.add(source.project_source_id);
        if (failed) source.current_recheck = null;
        else {
          const followUp = collect(ctx, project, [source], "MANUAL_COLLECTION");
          finishLater(ctx.state, project, 2900, () => {
            source.current_recheck = null;
            if (followUp.status === "SUCCEEDED") source.current_issue = null;
          });
        }
      });
    return response(202, source.current_recheck);
  });
}
