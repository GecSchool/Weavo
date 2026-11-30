import { now } from "../../timeline.mjs";
import { demoProjectId, demoPublishedSourceId, makeSource } from "../projects.mjs";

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
export function sampleValue(field, text) {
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
