"use client";

import type { ProjectKeyService } from "../types/apiKeys";
import { createServiceContext } from "@/shared/model/createServiceContext";
import type { RecordService } from "../types/records";

export const { Provider: DataServicesProvider, useService: useDataServices } =
  createServiceContext<DataServices>("DataServices");

export type DataServices = {
  keys: (projectId: string) => ProjectKeyService;
  origin: string;
  records: (projectId: string, version: number) => RecordService;
};
