import {
  changeDetailTarget,
  createEmptyDetail,
  detailOpenActions,
} from "../model/analysisRules";
import { RuleInput } from "./RuleInput";
import { RuleSelect } from "./RuleSelect";

export function DetailInputs({
  detail,
  onChange,
}: {
  detail: ReturnType<typeof createEmptyDetail>;
  onChange: (value: ReturnType<typeof createEmptyDetail>) => void;
}) {
  return (
    <>
      <RuleSelect
        label="Open in"
        path="detail_navigation.open.target"
        value={detail.open.target}
        options={["CURRENT_TAB", "NEW_TAB", "MODAL"]}
        onChange={(target) => onChange(changeDetailTarget(detail, target))}
      />
      <RuleSelect
        label="Open action"
        path="detail_navigation.open.type"
        value={detail.open.type}
        options={detailOpenActions(detail.open.target)}
        onChange={(type) =>
          onChange({ ...detail, open: { ...detail.open, type } })
        }
      />
      <RuleInput
        label="Open selector"
        path="detail_navigation.open.selector"
        value={detail.open.selector}
        onChange={(selector) =>
          onChange({ ...detail, open: { ...detail.open, selector } })
        }
      />
      {detail.open.type === "LINK" && (
        <RuleInput
          label="Link URL attribute"
          path="detail_navigation.open.url_attribute"
          value={detail.open.url_attribute ?? ""}
          onChange={(url_attribute) =>
            onChange({ ...detail, open: { ...detail.open, url_attribute } })
          }
        />
      )}
      <RuleInput
        label="Detail wait selector"
        path="detail_navigation.access.wait_selector"
        value={detail.access.wait_selector}
        onChange={(wait_selector) =>
          onChange({ ...detail, access: { ...detail.access, wait_selector } })
        }
      />
      {detail.open.target === "MODAL" && (
        <RuleInput
          label="Close selector"
          path="detail_navigation.return.selector"
          value={detail.return.selector ?? ""}
          onChange={(selector) =>
            onChange({ ...detail, return: { ...detail.return, selector } })
          }
        />
      )}
      <RuleInput
        label="Return wait selector"
        path="detail_navigation.return.wait_selector"
        value={detail.return.wait_selector}
        onChange={(wait_selector) =>
          onChange({ ...detail, return: { ...detail.return, wait_selector } })
        }
      />
    </>
  );
}
