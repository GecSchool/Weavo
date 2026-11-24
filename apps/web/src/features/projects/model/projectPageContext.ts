"use client";

import { createServiceContext } from "@/shared/model/createServiceContext";
import type { useCurrentAccount } from "@/features/auth/model/useCurrentAccount";
import type { useProjectDetails } from "./useProjectDetails";

const page = createServiceContext<{
  project: ReturnType<typeof useProjectDetails>;
  viewer: ReturnType<typeof useCurrentAccount>;
}>("ProjectPageWorkspace");

export const ProjectPageContext = page;
export const useProjectPageContext = page.useService;
