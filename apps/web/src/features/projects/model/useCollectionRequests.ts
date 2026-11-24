import { useMutation } from "@tanstack/react-query";
import { useRouter } from "next/navigation";
import type { CollectionService, RecheckReceipt } from "../types/collection";
import { dashboardHref } from "./projectLinks";

export function useCollectionRequests(
  service: CollectionService,
  projectId: string,
  remember: (sourceId: string, receipt: RecheckReceipt) => void,
  refresh: () => Promise<void>,
  refreshAfterUnconfirmedRequest: (error: Error) => void,
) {
  const router = useRouter();
  const collect = useMutation({
    mutationFn: (sourceId?: string) => service.collect(projectId, sourceId),
    onSuccess: (id) => {
      router.push(dashboardHref(projectId, { jobId: id }));
      void refresh();
    },
    onError: refreshAfterUnconfirmedRequest,
  });
  const recheck = useMutation({
    mutationFn: (sourceId: string) => service.recheck(projectId, sourceId),
    onSuccess: (ids, sourceId) => {
      remember(sourceId, ids);
      router.push(dashboardHref(projectId, { ...ids, sourceId }));
      void refresh();
    },
    onError: refreshAfterUnconfirmedRequest,
  });
  return { collect, recheck };
}
