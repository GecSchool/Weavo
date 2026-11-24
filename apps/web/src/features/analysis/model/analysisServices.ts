"use client";

import { useWebServices } from "@/features/webServices";

export function useAnalysisServices() {
  const { analysis } = useWebServices();
  if (!analysis) throw new Error("Analysis service is required.");
  return analysis;
}
