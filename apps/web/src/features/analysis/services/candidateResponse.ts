import {
  array,
  choice,
  integer,
  invalid,
  nullable,
  object,
  optionalString,
  string,
} from "./analysisResponseValues";
import {
  analysisFieldTypes,
  type AnalysisField,
  type Candidate,
  type DetailNavigation,
  type FieldConnector,
  type ListNavigation,
  type Pagination,
  type SourceRule,
} from "../types/analysis";

function parseField(value: unknown): AnalysisField {
  const data = object(value);
  if (typeof data.nullable !== "boolean") throw invalid();
  return {
    field_id: string(data.field_id),
    api_name: string(data.api_name),
    display_name: string(data.display_name),
    description: nullable(data.description, string),
    display_order: integer(data.display_order),
    type: choice(data.type, analysisFieldTypes),
    nullable: data.nullable,
    recommendation_reason: nullable(data.recommendation_reason ?? null, string),
  };
}

function parseDetail(value: unknown): DetailNavigation {
  const data = object(value);
  const access = object(data.access);
  const open = object(data.open);
  const back = object(data.return);
  return {
    access: {
      method: choice(access.method, ["BROWSER"]),
      wait_selector: string(access.wait_selector),
    },
    open: {
      type: choice(open.type, ["LINK", "CLICK"]),
      target: choice(open.target, ["CURRENT_TAB", "NEW_TAB", "MODAL"]),
      selector: string(open.selector),
      url_attribute: optionalString(open.url_attribute),
    },
    return: {
      type: choice(back.type, ["HISTORY_BACK", "CLOSE_TAB", "CLOSE"]),
      wait_selector: string(back.wait_selector),
      selector: optionalString(back.selector),
    },
  };
}

function parseConnector(value: unknown): FieldConnector {
  const data = object(value);
  const extract = data.extract == null ? null : object(data.extract);
  if (extract && extract.type !== "TEXT" && extract.type !== "ATTRIBUTE")
    throw invalid();
  return {
    field_id: string(data.field_id),
    location: choice(data.location, ["LIST", "DETAIL", "ABSENT"]),
    selector: nullable(data.selector ?? null, string),
    extract: extract
      ? extract.type === "TEXT"
        ? { type: "TEXT", attribute: null }
        : { type: "ATTRIBUTE", attribute: string(extract.attribute) }
      : null,
    parser:
      data.parser == null ? null : { code: string(object(data.parser).code) },
    detail_navigation: nullable(data.detail_navigation ?? null, parseDetail),
  };
}

function parsePagination(value: unknown): Pagination {
  const data = object(value);
  return {
    type: choice(data.type, [
      "NONE",
      "NEXT_LINK",
      "URL_TEMPLATE",
      "CLICK_NEXT",
      "LOAD_MORE",
      "SCROLL",
    ]),
    selector: optionalString(data.selector ?? undefined),
    url_attribute: optionalString(data.url_attribute ?? undefined),
    wait_selector: optionalString(data.wait_selector ?? undefined),
    url_template: optionalString(data.url_template),
    scroll_container_selector: optionalString(
      data.scroll_container_selector ?? undefined,
    ),
    start:
      data.start === undefined
        ? undefined
        : (() => {
            if (
              typeof data.start !== "number" ||
              !Number.isSafeInteger(data.start)
            )
              throw invalid();
            return data.start;
          })(),
    step: data.step === undefined ? undefined : integer(data.step),
  };
}

function parseNavigation(value: unknown): ListNavigation {
  const data = object(value);
  const access = object(data.list_access);
  return {
    list_url: string(data.list_url),
    item_selector: string(data.item_selector),
    list_access: {
      method: choice(access.method, ["HTTP", "BROWSER"]),
      wait_selector: nullable(access.wait_selector ?? null, string),
    },
    initial_actions: array(data.initial_actions, (value) => {
      const item = object(value);
      return {
        type: choice(item.type, ["CLICK"]),
        selector: string(item.selector),
        wait_selector: string(item.wait_selector),
      };
    }),
    pagination: parsePagination(data.pagination),
  };
}

function parseRule(value: unknown): SourceRule {
  const data = object(value);
  return {
    project_source_id: string(data.project_source_id),
    connector_revision: integer(data.connector_revision),
    navigation: parseNavigation(data.navigation),
    field_connectors: array(data.field_connectors, parseConnector),
  };
}

export function parseCandidate(value: unknown): Candidate {
  const data = object(value);
  return {
    fields: array(data.fields, parseField),
    source_rules: array(data.source_rules, parseRule),
    excluded_project_source_ids: array(
      data.excluded_project_source_ids,
      string,
    ),
  };
}
