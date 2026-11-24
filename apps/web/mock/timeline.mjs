export const now = () => new Date().toISOString();
export function finishLater(state, project, delay, action) {
  const timer = setTimeout(() => {
    if (state.projects.get(project.project_id) === project) action();
  }, delay);
  timer.unref();
}
export function newJob(ctx, project, type, status, sources) {
  const job = {
    job_id: ctx.id(),
    job_type: type,
    status,
    created_at: now(),
    sources,
  };
  ctx.state.jobs.set(job.job_id, { projectId: project.project_id, job });
  return job;
}
export function jobSource(source, status, error = null) {
  return {
    project_source_id: source.project_source_id,
    status,
    error,
    last_success_at: source.last_success_at,
    next_scheduled_at: source.next_scheduled_at,
    duration_ms: source.duration_ms,
    list_item_count: source.list_item_count,
    normal_extracted_record_count: source.normal_extracted_record_count,
  };
}
export function setIssue(source, code) {
  source.status = "NEEDS_REVIEW";
  source.current_issue = {
    code,
    recheck_allowed: ["EMPTY_LIST", "EMPTY_EXTRACTION"].includes(code),
  };
}
