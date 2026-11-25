import {
  divider,
  muted,
  subsectionTitle,
} from "@/shared/components/workspaceStyles";
import { Table } from "@/shared/components/ui/Table";
import type { ActiveSchema } from "@/features/projects/types/activeSchema";
import { CopyAction } from "./CopyAction";
import { apiGuide } from "../model/apiGuide";

export function ApiGuide({
  projectId,
  schema,
  base,
  changing,
  lastConfirmed,
}: {
  projectId: string;
  schema: ActiveSchema;
  base?: string;
  changing: boolean;
  lastConfirmed: boolean;
}) {
  const { version, endpointTitle, path, command } = apiGuide({
    projectId,
    schema,
    base,
    lastConfirmed,
  });
  return (
    <>
      <section className="grid gap-3" aria-label={endpointTitle}>
        <div className="flex flex-wrap items-center justify-between gap-2">
          <h2 className={subsectionTitle}>{endpointTitle}</h2>
          <span className="text-body-xs text-muted-foreground">
            v{version} · {lastConfirmed ? "Last confirmed" : "Active"}
          </span>
        </div>
        <div className="flex flex-wrap items-center justify-between gap-2">
          <code className="min-w-0 font-code text-code-sm break-all">
            GET {path}
          </code>
          <CopyAction key={path} value={path} label="Copy endpoint path" />
        </div>
        {!lastConfirmed && changing && (
          <p className={muted}>
            This version remains available while project changes are being
            reviewed or applied.
          </p>
        )}
        {!lastConfirmed && version > 1 && (
          <p className={muted}>
            Older API versions have ended. Update integrations to use v{version}
            .
          </p>
        )}
      </section>
      <section className="grid gap-3" aria-label="Authenticate your request">
        <div className="grid gap-1">
          <h2 className={subsectionTitle}>Authenticate your request</h2>
          <p className={muted}>
            Send a read-only project key using the X-API-Key header.
          </p>
        </div>
        <div className="flex flex-wrap items-center justify-between gap-2 rounded-lg bg-secondary p-4">
          <pre className="m-0 min-w-0 max-w-full font-code text-code-sm whitespace-pre-wrap break-all">
            {command}
          </pre>
          <CopyAction key={command} value={command} label="Copy curl example" />
        </div>
        <details className="grid gap-4 border-0 border-t border-solid border-border pt-4 text-body-sm">
          <summary className="cursor-pointer text-label-sm">
            Request options and responses
          </summary>
          <div className="mt-4 grid gap-4">
            <p className={muted}>
              Use <code>filter[field][operator]</code> for AND conditions,{" "}
              <code>sort_by</code> and <code>sort_order</code> for sorting,{" "}
              <code>fields</code> for column selection, and <code>limit</code>{" "}
              for 1–500 records per request (default 100).
            </p>
            <p className={muted}>
              Send the returned <code>next_cursor</code> as <code>cursor</code>{" "}
              to continue. On 409, restart from the first result. Follow the
              active endpoint after a 410. On 429, wait for the duration in the{" "}
              <code>Retry-After</code> header.
            </p>
            {schema.fields.length > 0 && (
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
                  {schema.fields.map(({ field_id, api_name, type }) => (
                    <tr key={field_id} className={divider}>
                      <td className="break-all py-2">
                        <code>{api_name}</code>
                      </td>
                      <td className="py-2">{type}</td>
                    </tr>
                  ))}
                </tbody>
              </Table>
            )}
          </div>
        </details>
      </section>
    </>
  );
}
