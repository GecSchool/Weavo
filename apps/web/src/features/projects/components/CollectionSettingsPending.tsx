import Link from "next/link";
import { Button, buttonClasses } from "@/shared/components/ui/Button";
import { Skeleton } from "@/shared/components/ui/Skeleton";
import { CollectionConfigurationSection } from "./CollectionConfigurationSection";
import { CollectionSourcesTable } from "./CollectionSourcesTable";

export function CollectionSettingsPending({
  label,
  projectId,
}: {
  label: string;
  projectId?: string;
}) {
  return (
    <>
      <CollectionConfigurationSection>
        <CollectionSourcesTable label={label} />
      </CollectionConfigurationSection>
      <div className="flex flex-wrap items-center justify-between gap-3 lg:mt-workspace-inset">
        {projectId ? (
          <Link
            href={`/projects/${encodeURIComponent(projectId)}`}
            className={buttonClasses({
              variant: "outline",
              className: "no-underline",
            })}
          >
            Back to dashboard
          </Link>
        ) : (
          <Button variant="outline" disabled>
            Back to dashboard
          </Button>
        )}
        <Skeleton className="h-(--size-control-default) w-32" />
      </div>
    </>
  );
}
