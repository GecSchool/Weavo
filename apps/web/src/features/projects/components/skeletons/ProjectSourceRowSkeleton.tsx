import { ProjectSourceRowLayout } from "../ProjectSourceRowLayout";
import { DashboardActionSkeleton } from "./DashboardActionSkeleton";
import { DashboardTextSkeleton } from "./DashboardTextSkeleton";

export function ProjectSourceRowSkeleton() {
  return (
    <ProjectSourceRowLayout
      ariaHidden
      url={<DashboardTextSkeleton size="wide" animation="shimmer" />}
      lastRun={<DashboardTextSkeleton size="long" animation="shimmer" />}
      status={<DashboardTextSkeleton size="short" animation="shimmer" />}
      details={<DashboardActionSkeleton wide animation="shimmer" />}
      nextRun={<DashboardTextSkeleton size="wide" animation="shimmer" />}
      duration={<DashboardTextSkeleton size="medium" animation="shimmer" />}
      counts={<DashboardTextSkeleton size="long" animation="shimmer" />}
      run={<DashboardActionSkeleton animation="shimmer" />}
    />
  );
}
