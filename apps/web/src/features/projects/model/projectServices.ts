"use client";

import { createServiceContext } from "@/shared/model/createServiceContext";
import type { ProjectService } from "../types/projectApi";

export const {
  Provider: ProjectServiceProvider,
  useService: useProjectService,
} = createServiceContext<ProjectService>("ProjectService");
