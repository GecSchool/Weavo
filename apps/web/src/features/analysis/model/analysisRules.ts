import type {
  ActiveSchema,
  AnalysisField,
  AnalysisSnapshot,
  Candidate,
  CandidateChanges,
  DetailNavigation,
  FieldConnector,
  ListNavigation,
  Pagination,
  SourceRule,
} from "../types/analysis";

const reserved = new Set([
  "record_id",
  "source_id",
  "source_url",
  "project_id",
  "collected_at",
]);

export function connectorForField(
  source: SourceRule,
  fieldId: string,
): FieldConnector {
  return (
    source.field_connectors.find(({ field_id }) => field_id === fieldId) ?? {
      field_id: fieldId,
      location: "ABSENT",
    }
  );
}

export function validateField(
  field: AnalysisField,
  otherFields: AnalysisField[],
) {
  if (!field.display_name.trim()) return "Enter a display name.";
  if (
    !/^[a-z][a-z0-9]*(?:_[a-z0-9]+)*$/.test(field.api_name) ||
    field.api_name.length > 64 ||
    reserved.has(field.api_name)
  ) {
    return "Use a non-reserved API name in lowercase snake_case, up to 64 characters.";
  }
  if (
    otherFields.some(
      (other) =>
        other.field_id !== field.field_id && other.api_name === field.api_name,
    )
  ) {
    return "This API name is already in use.";
  }
  if (
    !Number.isSafeInteger(field.display_order) ||
    field.display_order < 0 ||
    otherFields.some(
      (other) =>
        other.field_id !== field.field_id &&
        other.display_order === field.display_order,
    )
  ) {
    return "Use a unique display order of zero or greater.";
  }
}

export function fieldChange(
  field: AnalysisField,
  previous?: AnalysisField,
): CandidateChanges {
  const value: NonNullable<CandidateChanges["fields"]>[number] = {
    field_id: field.field_id,
  };
  if (!previous || field.api_name !== previous.api_name)
    value.api_name = field.api_name;
  if (!previous || field.display_name !== previous.display_name)
    value.display_name = field.display_name;
  if (!previous || field.type !== previous.type) value.type = field.type;
  if (!previous || field.display_order !== previous.display_order)
    value.display_order = field.display_order;
  if (!previous || field.description !== previous.description)
    value.description = field.description;
  if (!previous) value.nullable = true;
  return Object.keys(value).length > 1 ? { fields: [value] } : {};
}

export function sameDraftValue(left: unknown, right: unknown) {
  return JSON.stringify(left) === JSON.stringify(right);
}

function reapplyProperties<T extends object>(base: T, edited: T, latest: T): T {
  const next = { ...latest };
  for (const key of Object.keys(edited) as (keyof T)[]) {
    if (!sameDraftValue(base[key], edited[key])) next[key] = edited[key];
  }
  return next;
}

export function reapplyCommonField(
  base: AnalysisField,
  edited: AnalysisField,
  latest: AnalysisField,
): AnalysisField {
  return { ...latest, ...fieldChange(edited, base).fields?.[0] };
}

export function reapplyListNavigation(
  base: ListNavigation,
  edited: ListNavigation,
  latest: ListNavigation,
): ListNavigation | undefined {
  const { pagination: original } = base;
  const { pagination: local } = edited;
  const { pagination: current } = latest;
  let pagination = current;
  if (!sameDraftValue(original, local)) {
    if (local.type !== original.type) pagination = local;
    else if (current.type !== original.type) return;
    else pagination = reapplyProperties(original, local, current);
  }
  const compatible =
    latest.list_access.method !== "HTTP" ||
    ["NONE", "NEXT_LINK", "URL_TEMPLATE"].includes(pagination.type);
  if (!compatible) return;
  return {
    ...latest,
    item_selector:
      edited.item_selector === base.item_selector
        ? latest.item_selector
        : edited.item_selector,
    pagination,
  };
}

function sameDetailAction(left: DetailNavigation, right: DetailNavigation) {
  return (
    left.open.target === right.open.target && left.open.type === right.open.type
  );
}

function reapplyDetail(
  base: DetailNavigation,
  edited: DetailNavigation,
  latest: DetailNavigation,
): DetailNavigation | undefined {
  const access = reapplyProperties(base.access, edited.access, latest.access);
  if (!sameDetailAction(base, edited)) return { ...edited, access };
  if (!sameDetailAction(base, latest)) return;
  return {
    access,
    open: reapplyProperties(base.open, edited.open, latest.open),
    return: reapplyProperties(base.return, edited.return, latest.return),
  };
}

export function reapplyFieldConnector(
  base: FieldConnector,
  edited: FieldConnector,
  latest: FieldConnector,
): FieldConnector | undefined {
  if (sameDraftValue(base, edited)) return latest;
  const extract = sameDraftValue(base.extract, edited.extract)
    ? latest.extract
    : edited.extract;
  if (edited.location !== base.location)
    return { ...edited, extract, parser: latest.parser };
  if (latest.location !== base.location) return;
  let detail = latest.detail_navigation;
  if (!sameDraftValue(base.detail_navigation, edited.detail_navigation)) {
    const baseline = base.detail_navigation;
    const local = edited.detail_navigation;
    if (baseline && local) {
      if (!detail) return;
      detail = reapplyDetail(baseline, local, detail);
      if (!detail) return;
    } else {
      detail = local;
    }
  }
  return {
    ...latest,
    selector:
      edited.selector === base.selector ? latest.selector : edited.selector,
    extract,
    detail_navigation: detail,
  };
}

export function createEmptyDetail(): DetailNavigation {
  return {
    access: { method: "BROWSER", wait_selector: "" },
    open: {
      type: "LINK",
      selector: "",
      target: "CURRENT_TAB",
      url_attribute: "href",
    },
    return: { type: "HISTORY_BACK", wait_selector: "" },
  };
}

export function changeDetailTarget(
  detail: DetailNavigation,
  target: DetailNavigation["open"]["target"],
): DetailNavigation {
  const returnType = {
    CURRENT_TAB: "HISTORY_BACK",
    NEW_TAB: "CLOSE_TAB",
    MODAL: "CLOSE",
  } as const;
  return {
    ...detail,
    open: {
      ...detail.open,
      target,
      type: target === "MODAL" ? "CLICK" : detail.open.type,
    },
    return: {
      type: returnType[target],
      wait_selector: detail.return.wait_selector,
      ...(target === "MODAL" ? { selector: "" } : {}),
    },
  };
}

export function validateConnector(rule: FieldConnector) {
  if (rule.location === "ABSENT") return;
  if (!rule.selector?.trim())
    return "Enter a CSS selector for the field value.";
  if (rule.extract?.type === "ATTRIBUTE" && !rule.extract.attribute.trim())
    return "Enter the attribute name.";
  if (rule.location === "DETAIL") {
    const detail = rule.detail_navigation;
    if (
      !detail?.open.selector.trim() ||
      !detail.access.wait_selector.trim() ||
      !detail.return.wait_selector.trim()
    ) {
      return "Enter the detail button or link, the detail wait selector and the return wait selector.";
    }
    if (detail.open.target === "MODAL" && !detail.return.selector?.trim())
      return "Enter the selector that closes the modal.";
    if (detail.open.type === "LINK" && !detail.open.url_attribute?.trim())
      return "Enter the URL attribute on the detail link.";
  }
}

function validHttpTemplate(template: string) {
  const parts = template.split("{value}");
  if (parts.length !== 2) return false;
  const exampleUrl = parts.join("0");
  if (
    !/^https?:\/\/[^/?#]+/i.test(exampleUrl) ||
    /[\s\\{}<>"^|]|%(?![a-f0-9]{2})/i.test(exampleUrl)
  )
    return false;
  try {
    return !!new URL(exampleUrl).hostname;
  } catch {
    return false;
  }
}

function navigationInteger(value: number | undefined): value is number {
  return (
    typeof value === "number" &&
    Number.isInteger(value) &&
    value >= -2147483648 &&
    value <= 2147483647
  );
}

export function validateListNavigation(value: ListNavigation) {
  if (!value.item_selector.trim())
    return "Enter the selector that identifies each list item.";
  const p = value.pagination;
  if (
    p.type === "NEXT_LINK" &&
    (!p.selector?.trim() || !p.url_attribute?.trim())
  )
    return "Enter the next link selector and URL attribute.";
  if (
    (p.type === "CLICK_NEXT" || p.type === "LOAD_MORE") &&
    !p.selector?.trim()
  )
    return "Enter the button selector.";
  if (
    ["CLICK_NEXT", "LOAD_MORE", "SCROLL"].includes(p.type) &&
    !p.wait_selector?.trim()
  )
    return "Enter the wait selector.";
  if (p.type === "URL_TEMPLATE") {
    if (!validHttpTemplate(p.url_template ?? ""))
      return "Enter a valid absolute HTTP(S) template URL with one {value}.";
    if (!navigationInteger(p.start) || !navigationInteger(p.step) || p.step < 1)
      return "Use a whole-number start from -2147483648 to 2147483647 and a step from 1 to 2147483647.";
  }
}

export function connectorChange(
  sourceId: string,
  rule: FieldConnector,
): CandidateChanges {
  if (rule.location === "ABSENT") {
    return {
      source_rules: [
        {
          project_source_id: sourceId,
          field_connectors: [
            {
              field_id: rule.field_id,
              location: "ABSENT",
              selector: null,
              extract: null,
              parser: null,
              detail_navigation: null,
            },
          ],
        },
      ],
    };
  }
  return {
    source_rules: [
      {
        project_source_id: sourceId,
        field_connectors: [
          {
            ...rule,
            extract: rule.extract ?? { type: "TEXT", attribute: null },
            detail_navigation:
              rule.location === "DETAIL" ? rule.detail_navigation : null,
          },
        ],
      },
    ],
  };
}

export function validationMatches(
  snapshot: AnalysisSnapshot,
  allowEmptyRemoval = false,
) {
  if (
    snapshot.status !== "READY" ||
    snapshot.validation_status !== "PASSED" ||
    snapshot.candidate_revision < 1 ||
    !snapshot.candidate
  )
    return false;
  const candidate = snapshot.candidate;
  const included = candidate.source_rules.filter(
    (rule) =>
      !candidate.excluded_project_source_ids.includes(rule.project_source_id),
  );
  return (
    (included.length > 0 || allowEmptyRemoval) &&
    included.every(({ project_source_id }) => {
      const result = snapshot.sources.find(
        (source) => source.project_source_id === project_source_id,
      );
      return (
        result?.status === "SUCCEEDED" &&
        result.validation_revision === snapshot.candidate_revision
      );
    })
  );
}

type FieldChange = {
  label: string;
  before: string;
  after: string;
  structural: boolean;
};

function structure(
  field: Pick<AnalysisField, "api_name" | "type" | "nullable">,
) {
  return `${field.api_name} · ${field.type} · ${field.nullable ? "Nullable" : "Required"}`;
}

export function compareFields(active: ActiveSchema, candidate: Candidate) {
  const changes: FieldChange[] = [];
  for (const field of active.fields) {
    const label = field.display_name;
    const replacement = candidate.fields.find(
      (item) => item.field_id === field.field_id,
    );
    if (!replacement) {
      changes.push({
        label,
        before: structure(field),
        after: "Removed",
        structural: true,
      });
      continue;
    }
    if (
      field.api_name !== replacement.api_name ||
      field.type !== replacement.type ||
      field.nullable !== replacement.nullable
    ) {
      changes.push({
        label,
        before: structure(field),
        after: structure(replacement),
        structural: true,
      });
    }
    if (field.display_name !== replacement.display_name) {
      changes.push({
        label: `${label} · Display name`,
        before: field.display_name,
        after: replacement.display_name,
        structural: false,
      });
    }
    if (
      field.description !== undefined &&
      field.description !== replacement.description
    ) {
      changes.push({
        label: `${label} · Description`,
        before: field.description ?? "—",
        after: replacement.description ?? "—",
        structural: false,
      });
    }
    if (
      field.display_order != null &&
      field.display_order !== replacement.display_order
    ) {
      changes.push({
        label: `${label} · Order`,
        before: String(field.display_order + 1),
        after: String(replacement.display_order + 1),
        structural: false,
      });
    }
  }
  for (const field of candidate.fields) {
    if (!active.fields.some((item) => item.field_id === field.field_id)) {
      changes.push({
        label: field.display_name,
        before: "—",
        after: structure(field),
        structural: true,
      });
    }
  }
  return changes;
}

const paginationChoices = [
  "NONE",
  "NEXT_LINK",
  "URL_TEMPLATE",
  "CLICK_NEXT",
  "LOAD_MORE",
  "SCROLL",
] as const;

export function allowedPagination(
  value: ListNavigation,
): readonly Pagination["type"][] {
  return value.list_access.method === "HTTP"
    ? ["NONE", "NEXT_LINK", "URL_TEMPLATE"]
    : paginationChoices;
}

export function changePagination(
  value: ListNavigation,
  type: Pagination["type"],
): ListNavigation {
  return {
    ...value,
    pagination:
      type === "NEXT_LINK" ? { type, url_attribute: "href" } : { type },
  };
}

export function changeFieldLocation(
  rule: FieldConnector,
  location: FieldConnector["location"],
): FieldConnector {
  return {
    ...rule,
    location,
    detail_navigation:
      location === "DETAIL"
        ? (rule.detail_navigation ?? createEmptyDetail())
        : null,
  };
}

export function changeExtractionKind(
  rule: FieldConnector,
  type: "TEXT" | "ATTRIBUTE",
): FieldConnector {
  return {
    ...rule,
    extract:
      type === "TEXT" ? { type, attribute: null } : { type, attribute: "" },
  };
}

export function detailOpenActions(
  target: DetailNavigation["open"]["target"],
): readonly DetailNavigation["open"]["type"][] {
  return target === "MODAL" ? ["CLICK"] : ["LINK", "CLICK"];
}
