import Link from "next/link";

import { Icon } from "@/shared/components/ui/Icon";
import { dashboardHref } from "../model/useProjectDashboard";
import { textLink } from "./collectionStyles";

export function BackToDashboard({ projectId }: { projectId: string }) {
  return (
    <Link
      href={dashboardHref(projectId)}
      className={`${textLink} flex items-center gap-2`}
    >
      <Icon name="back" size="sm" /> Dashboard
    </Link>
  );
}
