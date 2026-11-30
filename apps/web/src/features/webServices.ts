"use client";

import type { CollectionService } from "./projects/types/collection";
import type { AnalysisServices } from "./analysis/types/analysis";
import { createServiceContext } from "@/shared/model/createServiceContext";
import type { ProjectService } from "./projects/types/projectApi";

type WebServices = {
  collection: CollectionService;
  analysis: AnalysisServices;
  projects: ProjectService;
};

export const { Provider: WebServicesProvider, useService: useWebServices } =
  createServiceContext<Partial<WebServices>>("WebServices");
