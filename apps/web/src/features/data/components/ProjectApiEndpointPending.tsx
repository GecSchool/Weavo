import { Skeleton } from "@/shared/components/ui/Skeleton";
import { subsectionTitle } from "@/shared/components/workspaceStyles";
import { ApiAuthenticationSection } from "./ApiAuthenticationSection";
import { CopyableCode } from "./CopyableCode";

export function ProjectApiEndpointPending({ label }: { label: string }) {
  return (
    <>
      <section className="grid gap-3" aria-label="Active endpoint">
        <div className="flex flex-wrap items-center justify-between gap-2">
          <h2 className={subsectionTitle}>Active endpoint</h2>
          <Skeleton className="w-16" />
        </div>
        <p role="status" className="sr-only">
          {label}
        </p>
        <CopyableCode label="endpoint path" pendingPrefix="GET " />
      </section>
      <ApiAuthenticationSection>
        <CopyableCode
          label="curl example"
          multiline
          pendingPrefix="curl -H 'X-API-Key: YOUR_API_KEY' "
        />
      </ApiAuthenticationSection>
    </>
  );
}
