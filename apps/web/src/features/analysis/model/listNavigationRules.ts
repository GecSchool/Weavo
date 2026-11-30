import type { ListNavigation, Pagination } from "../types/analysis";
import { reapplyProperties, sameDraftValue } from "./draftValues";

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

const PAGINATION_CHOICES = [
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
    : PAGINATION_CHOICES;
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
