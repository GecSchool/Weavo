"use client";

import type { AnalysisServices } from "./analysis/types/analysis";
import { createServiceContext } from "@/shared/model/createServiceContext";
import type { ProjectService } from "./projects/types/projectApi";

type WebServices = {
  analysis: AnalysisServices;
  projects: ProjectService;
};

export const { Provider: WebServicesProvider, useService: useWebServices } =
  createServiceContext<Partial<WebServices>>("WebServices");
