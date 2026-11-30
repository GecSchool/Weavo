import { useContext } from "react";
import { RuleIssueIds } from "./RuleIssueContext";
import {
  changeDetailTarget,
  createEmptyDetail,
  detailOpenActions,
} from "../model/fieldConnectorRules";
import { RuleInput } from "./RuleInput";
import { RuleSelect } from "./RuleSelect";

export function DetailInputs({
  detail,
  onChange,
}: {
  detail: ReturnType<typeof createEmptyDetail>;
  onChange: (value: ReturnType<typeof createEmptyDetail>) => void;
}) {
  const issues = useContext(RuleIssueIds);
  const advancedInvalid = [...issues.keys()].some((path) =>
    /detail_navigation\.(access|return|open\.(target|url_attribute))/.test(
      path,
    ),
  );
  return (
    <>
      <p className="m-0 text-rule-caption uppercase text-muted-foreground">
        Detail page navigation
      </p>
      <RuleSelect
        compactLabel
        label="Open action"
        path="detail_navigation.open.type"
        value={detail.open.type}
        options={detailOpenActions(detail.open.target)}
        onChange={(type) =>
          onChange({ ...detail, open: { ...detail.open, type } })
        }
      />
      <RuleInput
        compactLabel
        label="Open selector"
        path="detail_navigation.open.selector"
        value={detail.open.selector}
        onChange={(selector) =>
          onChange({ ...detail, open: { ...detail.open, selector } })
        }
      />
      <details className="text-body-sm" open={advancedInvalid || undefined}>
        <summary className="cursor-pointer text-label-xs">
          Advanced navigation options
        </summary>
        <div className="mt-2 grid gap-3">
          <RuleSelect
            compactLabel
            label="Open in"
            path="detail_navigation.open.target"
            value={detail.open.target}
            options={["CURRENT_TAB", "NEW_TAB", "MODAL"]}
            onChange={(target) => onChange(changeDetailTarget(detail, target))}
          />
          {detail.open.type === "LINK" && (
            <RuleInput
              compactLabel
              label="Link URL attribute"
              path="detail_navigation.open.url_attribute"
              value={detail.open.url_attribute ?? ""}
              onChange={(url_attribute) =>
                onChange({ ...detail, open: { ...detail.open, url_attribute } })
              }
            />
          )}
          <RuleInput
            compactLabel
            label="Detail wait selector"
            path="detail_navigation.access.wait_selector"
            value={detail.access.wait_selector}
            onChange={(wait_selector) =>
              onChange({
                ...detail,
                access: { ...detail.access, wait_selector },
              })
            }
          />
          {detail.open.target === "MODAL" && (
            <RuleInput
              compactLabel
              label="Close selector"
              path="detail_navigation.return.selector"
              value={detail.return.selector ?? ""}
              onChange={(selector) =>
                onChange({ ...detail, return: { ...detail.return, selector } })
              }
            />
          )}
          <RuleInput
            compactLabel
            label="Return wait selector"
            path="detail_navigation.return.wait_selector"
            value={detail.return.wait_selector}
            onChange={(wait_selector) =>
              onChange({
                ...detail,
                return: { ...detail.return, wait_selector },
              })
            }
          />
        </div>
      </details>
    </>
  );
}
