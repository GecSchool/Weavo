"use client";

import { createServiceContext } from "@/shared/model/createServiceContext";
import type { AnalysisServices } from "../types/analysis";

export const {
  Provider: AnalysisServicesProvider,
  useService: useAnalysisServices,
} = createServiceContext<AnalysisServices>("AnalysisServices");
