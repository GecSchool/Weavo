import { captureScreenLocation } from "./screenLocation";
import { useMutation } from "@tanstack/react-query";
import { useRouter } from "next/navigation";
import type { CollectionService } from "../types/collection";
import type { RecheckReceipt } from "../types/projectApi";
import { dashboardHref } from "./projectLinks";

export function useCollectionRequests(
  service: CollectionService,
  projectId: string,
  trackCollection: (jobId: string) => void,
  remember: (sourceId: string, receipt: RecheckReceipt) => void,
  refresh: () => Promise<void>,
  refreshAfterUnconfirmedRequest: (error: Error) => void,
) {
  const router = useRouter();
  const collect = useMutation({
    mutationFn: (sourceId?: string) => service.collect(projectId, sourceId),
    onSuccess: (id) => {
      trackCollection(id);
      void refresh();
    },
    onError: refreshAfterUnconfirmedRequest,
  });
  const recheck = useMutation({
    mutationFn: (sourceId: string) => service.recheck(projectId, sourceId),
    onSuccess: (ids, sourceId) => {
      remember(sourceId, ids);
      void refresh();
    },
    onError: refreshAfterUnconfirmedRequest,
  });
  return {
    collect: {
      ...collect,
      mutate(sourceId?: string) {
        const isCurrentScreen = captureScreenLocation();
        collect.mutate(sourceId, {
          onSuccess: (jobId) => {
            if (isCurrentScreen())
              router.push(dashboardHref(projectId, { jobId }));
          },
        });
      },
    },
    recheck: {
      ...recheck,
      mutate(sourceId: string) {
        const isCurrentScreen = captureScreenLocation();
        recheck.mutate(sourceId, {
          onSuccess: (ids) => {
            if (isCurrentScreen())
              router.push(dashboardHref(projectId, { ...ids, sourceId }));
          },
        });
      },
    },
  };
}
