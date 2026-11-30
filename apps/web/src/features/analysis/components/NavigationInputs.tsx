import { completeHttpUrl } from "@/shared/model/completeHttpUrl";
import { type ListNavigation, type Pagination } from "../types/analysis";

import { RuleInput } from "./RuleInput";
import { RuleSelect } from "./RuleSelect";

import {
  allowedPagination,
  changePagination,
} from "../model/listNavigationRules";

export function NavigationInputs({
  value,
  onChange,
}: {
  value: ListNavigation;
  onChange: (next: ListNavigation) => void;
}) {
  const p = value.pagination;
  const update = (update: Partial<Pagination>) =>
    onChange({ ...value, pagination: { ...p, ...update } });
  const allowed = allowedPagination(value);
  return (
    <>
      <p className="m-0 break-all text-body-sm text-muted-foreground">
        {value.list_url}
      </p>
      <RuleInput
        label="List item selector"
        path="item_selector"
        value={value.item_selector}
        onChange={(item_selector) => onChange({ ...value, item_selector })}
      />
      <RuleSelect
        label="Pagination"
        path="pagination.type"
        value={p.type}
        options={allowed}
        onChange={(type) => onChange(changePagination(value, type))}
      />
      {["NEXT_LINK", "CLICK_NEXT", "LOAD_MORE"].includes(p.type) && (
        <RuleInput
          label="Next-page selector"
          path="pagination.selector"
          value={p.selector ?? ""}
          onChange={(selector) => update({ selector })}
        />
      )}
      {p.type === "NEXT_LINK" && (
        <RuleInput
          label="URL attribute"
          path="pagination.url_attribute"
          value={p.url_attribute ?? ""}
          onChange={(url_attribute) => update({ url_attribute })}
        />
      )}
      {["CLICK_NEXT", "LOAD_MORE", "SCROLL"].includes(p.type) && (
        <RuleInput
          label="Page wait selector"
          path="pagination.wait_selector"
          value={p.wait_selector ?? ""}
          onChange={(wait_selector) => update({ wait_selector })}
        />
      )}
      {p.type === "SCROLL" && (
        <RuleInput
          label="Scroll container selector (optional)"
          path="pagination.scroll_container_selector"
          value={p.scroll_container_selector ?? ""}
          onChange={(text) =>
            update({ scroll_container_selector: text || undefined })
          }
        />
      )}
      {p.type === "URL_TEMPLATE" && (
        <>
          <RuleInput
            label="List URL template"
            path="pagination.url_template"
            value={p.url_template ?? ""}
            type="url"
            onChange={(url_template) => update({ url_template })}
            onBlur={(text) => {
              const url_template = completeHttpUrl(text);
              if (url_template !== text) update({ url_template });
            }}
          />
          <RuleInput
            label="Start"
            path="pagination.start"
            type="number"
            value={p.start === undefined ? "" : String(p.start)}
            onChange={(text) =>
              update({ start: text === "" ? undefined : Number(text) })
            }
          />
          <RuleInput
            label="Step"
            path="pagination.step"
            type="number"
            value={p.step === undefined ? "" : String(p.step)}
            onChange={(text) =>
              update({ step: text === "" ? undefined : Number(text) })
            }
          />
        </>
      )}
    </>
  );
}
