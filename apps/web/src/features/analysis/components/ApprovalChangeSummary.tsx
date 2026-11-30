import { Table } from "@/shared/components/ui/Table";
import type { compareFields } from "../model/schemaChanges";
import type { compareApprovalSources } from "../model/analysisApprovalData";

export function ApprovalChangeSummary({
  activeVersion,
  draftVersion,
  replacesVersion,
  changes,
  sourceComparison,
}: {
  activeVersion: number;
  draftVersion: number | undefined;
  replacesVersion: boolean | undefined;
  changes: ReturnType<typeof compareFields>;
  sourceComparison: ReturnType<typeof compareApprovalSources>;
}) {
  return (
    <Table
      variant="lined"
      className="table-fixed [&_th]:wrap-anywhere [&_th]:pr-3 [&_td]:wrap-anywhere [&_td]:pr-3"
    >
      <caption className="sr-only">Changes before approval</caption>
      <colgroup>
        <col className="w-[32%]" />
        <col className="w-[32%]" />
        <col />
      </colgroup>
      <thead className="text-body-xs text-muted-foreground">
        <tr>
          <th scope="col" className="font-normal">
            Change
          </th>
          <th scope="col" className="font-normal">
            Currently active
          </th>
          <th scope="col" className="font-normal">
            Draft
          </th>
        </tr>
      </thead>
      <tbody>
        <tr>
          <th scope="row" className="text-left font-normal">
            API schema
          </th>
          <td>v{activeVersion}</td>
          <td>
            {replacesVersion
              ? `v${draftVersion} after successful switch`
              : `v${draftVersion} retained`}
          </td>
        </tr>
        {changes.map((change, index) => (
          <tr key={index}>
            <th scope="row" className="text-left font-normal">
              {change.label}
            </th>
            <td>{change.before}</td>
            <td>{change.after}</td>
          </tr>
        ))}
        <tr>
          <th scope="row" className="text-left font-normal">
            Sources
          </th>
          <td>{sourceComparison.connected} connected</td>
          <td>
            {[
              `${sourceComparison.included} included`,
              sourceComparison.added > 0 && `${sourceComparison.added} added`,
              sourceComparison.removals > 0 &&
                `${sourceComparison.removals} removal ${sourceComparison.removals === 1 ? "candidate" : "candidates"}`,
              sourceComparison.excluded > 0 &&
                `${sourceComparison.excluded} excluded`,
            ]
              .filter(Boolean)
              .join(" · ")}
          </td>
        </tr>
      </tbody>
    </Table>
  );
}
