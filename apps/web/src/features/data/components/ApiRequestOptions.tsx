import { divider, muted } from "@/shared/components/workspaceStyles";
import { Table } from "@/shared/components/ui/Table";
import type { ActiveSchema } from "@/features/projects/types/activeSchema";
import styles from "./ApiGuide.module.css";

export function ApiRequestOptions({
  fields,
}: {
  fields: ActiveSchema["fields"];
}) {
  return (
    <details
      className={`${styles.requestOptions} border-0 border-t border-solid border-border pt-4 text-body-sm`}
    >
      <summary className="cursor-pointer text-label-sm">
        Request options and responses
      </summary>
      <div className="mt-4 grid gap-4">
        <p className={muted}>
          Use <code>filter[field][operator]</code> for AND conditions,{" "}
          <code>sort_by</code> and <code>sort_order</code> for sorting,{" "}
          <code>fields</code> for column selection, and <code>limit</code> for
          1–500 records per request (default 100).
        </p>
        <p className={muted}>
          Send the returned <code>next_cursor</code> as <code>cursor</code> to
          continue. On 409, restart from the first result. Follow the active
          endpoint after a 410. On 429, wait for the duration in the{" "}
          <code>Retry-After</code> header.
        </p>
        {fields.length > 0 && (
          <Table variant="plain">
            <caption className="sr-only">Available API fields</caption>
            <thead>
              <tr>
                <th scope="col" className="py-2">
                  API field
                </th>
                <th scope="col" className="py-2">
                  Type
                </th>
              </tr>
            </thead>
            <tbody>
              {fields.map(({ fieldId, apiName, type }) => (
                <tr key={fieldId} className={divider}>
                  <td className="break-all py-2">
                    <code>{apiName}</code>
                  </td>
                  <td className="py-2">{type}</td>
                </tr>
              ))}
            </tbody>
          </Table>
        )}
      </div>
    </details>
  );
}
