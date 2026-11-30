import Link from "next/link";
import { Button } from "@/shared/components/ui/Button";
import { Icon } from "@/shared/components/ui/Icon";
import { dashboardHref } from "../model/projectLinks";
import { linkStyle, textLink } from "./collectionStyles";

export function BackToDashboard({
  projectId,
  appearance = "text",
}: {
  projectId?: string;
  appearance?: "text" | "button";
}) {
  if (appearance === "button") {
    return projectId ? (
      <Link href={dashboardHref(projectId)} className={linkStyle}>
        Back to dashboard
      </Link>
    ) : (
      <Button variant="outline" className="w-fit" disabled>
        Back to dashboard
      </Button>
    );
  }

  const label = (
    <>
      <Icon name="back" size="sm" /> Dashboard
    </>
  );
  return projectId ? (
    <Link
      href={dashboardHref(projectId)}
      className={`${textLink} flex items-center gap-2`}
    >
      {label}
    </Link>
  ) : (
    <span
      role="link"
      aria-disabled="true"
      className="flex w-fit items-center gap-2 text-label-sm text-muted-foreground"
    >
      {label}
    </span>
  );
}
