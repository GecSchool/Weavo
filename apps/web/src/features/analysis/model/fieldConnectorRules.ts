import type {
  CandidateChanges,
  DetailNavigation,
  FieldConnector,
  SourceRule,
} from "../types/analysis";
import { reapplyProperties, sameDraftValue } from "./draftValues";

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
