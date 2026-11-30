import { muted, subsectionTitle } from "@/shared/components/workspaceStyles";
import type { ActiveSchema } from "@/features/projects/types/activeSchema";
import { CopyableCode } from "./CopyableCode";
import { apiGuide } from "../model/apiGuide";
import { ApiAuthenticationSection } from "./ApiAuthenticationSection";
import { ApiRequestOptions } from "./ApiRequestOptions";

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
        <CopyableCode
          text={`GET ${path}`}
          copyValue={path}
          label="endpoint path"
        />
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
      <ApiAuthenticationSection>
        <CopyableCode text={command} label="curl example" />
        <ApiRequestOptions fields={schema.fields} />
      </ApiAuthenticationSection>
    </>
  );
}
