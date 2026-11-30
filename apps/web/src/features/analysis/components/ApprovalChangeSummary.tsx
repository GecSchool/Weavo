import { Table } from "@/shared/components/ui/Table";
import type { compareFields } from "../model/schemaChanges";

export function ApprovalChangeSummary({
  activeVersion,
  draftVersion,
  replacesVersion,
  changes,
}: {
  activeVersion: number;
  draftVersion: number | undefined;
  replacesVersion: boolean | undefined;
  changes: ReturnType<typeof compareFields>;
}) {
  return (
    <Table variant="lined">
      <thead className="text-body-xs">
        <tr>
          <th className="font-normal">Change</th>
          <th className="font-normal">Currently active</th>
          <th className="font-normal">Draft</th>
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
            <td>{change.label}</td>
            <td>{change.before}</td>
            <td>{change.after}</td>
          </tr>
        ))}
      </tbody>
    </Table>
  );
}
