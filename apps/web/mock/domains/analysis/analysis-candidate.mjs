import { response } from "../../http.mjs";
import { finishLater } from "../../timeline.mjs";
import { title } from "./analysis-samples.mjs";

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

export function saveDraft(ctx, project, draft) {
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
