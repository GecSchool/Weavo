"use client";

import { createServiceContext } from "@/shared/model/createServiceContext";
import type { ProjectService } from "./projects/types/projectApi";

type WebServices = {
  projects: ProjectService;
};

export const { Provider: WebServicesProvider, useService: useWebServices } =
  createServiceContext<Partial<WebServices>>("WebServices");
