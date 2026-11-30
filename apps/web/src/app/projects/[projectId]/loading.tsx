"use client";

import { usePathname } from "next/navigation";
import { renderAnalysisRoutePending } from "@/app/projects/analysisRoutePending";
import { LoadingPlaceholder } from "@/shared/components/LoadingPlaceholder";
import { Skeleton } from "@/shared/components/ui/Skeleton";

export default function Loading() {
  const analysis = renderAnalysisRoutePending(
    usePathname(),
    "Loading project page…",
  );
  if (analysis) return analysis;

  return (
    <main className="mx-auto w-full max-w-workspace-content px-6 py-8">
      <LoadingPlaceholder label="Loading project page…">
        <div className="grid gap-4">
          <Skeleton className="h-8 w-1/3" />
          <Skeleton className="h-4 w-2/3" />
          <Skeleton className="h-12 w-full" />
        </div>
      </LoadingPlaceholder>
    </main>
  );
}
