import { ProjectNotificationsSection } from "./ProjectNotificationsSection";
import { ProjectEmailPreference } from "./ProjectEmailPreference";
import { Button } from "@/shared/components/ui/Button";
import { Skeleton } from "@/shared/components/ui/Skeleton";
import {
  divider,
  muted,
  sectionTitle,
} from "@/shared/components/workspaceStyles";

export function ProjectSettingsPending({ label }: { label: string }) {
  return (
    <div className="grid gap-8">
      <p role="status" className="sr-only">
        {label}
      </p>
      <ProjectNotificationsSection>
        <ProjectEmailPreference
          checked={false}
          onChange={() => undefined}
          pending
        />
        <Button variant="outline" disabled>
          Save notifications
        </Button>
      </ProjectNotificationsSection>
      <section className="grid gap-3">
        <div className="flex flex-wrap items-center justify-between gap-3">
          <h2 className={sectionTitle}>Sources</h2>
          <Button variant="outline" disabled>
            Manage sources
          </Button>
        </div>
        <p className="m-0 text-body-xs text-muted-foreground">
          Source additions and removals are reviewed before they are applied.
        </p>
        {[0, 1].map((row) => (
          <div
            key={row}
            className={`${divider} flex items-center py-3 text-body-sm`}
            aria-hidden="true"
          >
            <div className="flex h-[1lh] w-full items-center">
              <Skeleton variant="text" className="w-56" />
            </div>
          </div>
        ))}
      </section>
      <section className="grid justify-items-start gap-2">
        <h2 className={sectionTitle}>Danger zone</h2>
        <p className={muted}>
          Deleting a project removes its data, API keys and source connections.
        </p>
        <p className={muted}>
          Other projects using shared sources are unaffected.
        </p>
        <Button variant="destructive" disabled>
          Delete project
        </Button>
      </section>
    </div>
  );
}
