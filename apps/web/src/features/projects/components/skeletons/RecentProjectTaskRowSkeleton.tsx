import { RecentProjectTaskRowLayout } from "../RecentProjectTaskRowLayout";
import { DashboardActionSkeleton } from "./DashboardActionSkeleton";
import { DashboardTextSkeleton } from "./DashboardTextSkeleton";

export function RecentProjectTaskRowSkeleton() {
  return (
    <RecentProjectTaskRowLayout
      ariaHidden
      title={<DashboardTextSkeleton size="wide" />}
      detail={<DashboardTextSkeleton size="long" />}
      action={<DashboardActionSkeleton />}
    />
  );
}
