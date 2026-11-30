import { useProjectList } from "./useProjectList";
import { useRouter } from "next/navigation";
import { useEffect } from "react";
import { useCurrentAccount } from "@/features/auth/model/useCurrentAccount";
import { useSignInMotion } from "@/features/auth/model/signInMotion";
import { chooseAvailableProject, readLastProject } from "./lastProject";
import { dashboardHref } from "./projectLinks";

export function useDashboardEntry() {
  const account = useCurrentAccount();
  const projects = useProjectList();
  const router = useRouter();
  const retargetMotion = useSignInMotion()?.retargetDestination;
  const userId = account.data?.userId;
  const items = projects.data;
  const failed = account.isError || projects.isError;

  useEffect(() => {
    if (failed || !userId || !items) return;

    const last = readLastProject(userId);
    const project = chooseAvailableProject(items, last);
    const href = project ? dashboardHref(project.id) : "/projects/new";
    retargetMotion?.(href);
    router.replace(href);
  }, [failed, items, retargetMotion, router, userId]);

  return {
    name: account.data?.name,
    failed,
    retrying:
      (account.isError && account.isFetching) ||
      (projects.isError && projects.isFetching),
    retry() {
      if (account.isError) void account.refetch();
      if (projects.isError) void projects.refetch();
    },
  };
}
