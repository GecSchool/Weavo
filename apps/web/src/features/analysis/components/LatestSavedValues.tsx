import {
  type AnalysisField,
  type FieldConnector,
  type ListNavigation,
} from "../types/analysis";

const fieldLocations = [
  { value: "LIST", label: "List page" },
  { value: "DETAIL", label: "Detail page" },
  { value: "ABSENT", label: "Not present" },
] as const;

export function LatestSavedValues({
  field,
  connector,
  navigation,
}: {
  field?: AnalysisField;
  connector?: FieldConnector;
  navigation?: ListNavigation;
}) {
  const detail = connector?.detail_navigation;
  const values: [string, string | number | null | undefined][] = field
    ? [
        ["Display name", field.display_name],
        ["API name", field.api_name],
        ["Type", field.type],
        ["Display order", field.display_order],
        ["Description", field.description],
      ]
    : connector
      ? [
          [
            "Location",
            fieldLocations.find(({ value }) => value === connector.location)
              ?.label,
          ],
          ["CSS selector", connector.selector],
          [
            "Extract",
            connector.extract?.type === "ATTRIBUTE"
              ? `Attribute · ${connector.extract.attribute}`
              : connector.extract?.type,
          ],
          [
            "Detail action",
            detail && `${detail.open.type} · ${detail.open.target}`,
          ],
          ["Open selector", detail?.open.selector],
          ["Detail wait selector", detail?.access.wait_selector],
          ["Link URL attribute", detail?.open.url_attribute],
          ["Return selector", detail?.return.selector],
          ["Return wait selector", detail?.return.wait_selector],
        ]
      : navigation
        ? [
            ["List access", navigation.list_access.method],
            ["List item selector", navigation.item_selector],
            ["Pagination", navigation.pagination.type],
            ["Next-page selector", navigation.pagination.selector],
            ["Page wait selector", navigation.pagination.wait_selector],
            [
              "Scroll container selector",
              navigation.pagination.scroll_container_selector,
            ],
            ["URL attribute", navigation.pagination.url_attribute],
            ["URL template", navigation.pagination.url_template],
            ["Start", navigation.pagination.start],
            ["Step", navigation.pagination.step],
          ]
        : [];
  if (!values.length) return null;
  return (
    <details className="text-body-sm">
      <summary className="cursor-pointer">Latest saved settings</summary>
      <dl className="my-2 grid grid-cols-[auto_minmax(0,1fr)] gap-x-4 gap-y-1">
        {values
          .filter(([, value]) => value != null)
          .map(([label, value]) => (
            <div className="contents" key={label}>
              <dt className="text-muted-foreground">{label}</dt>
              <dd className="m-0 break-all">{value}</dd>
            </div>
          ))}
      </dl>
    </details>
  );
}
