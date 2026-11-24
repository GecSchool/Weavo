"use client";

import { createServiceContext } from "@/shared/model/createServiceContext";
import type { RecordService } from "../types/records";

export const { Provider: DataServicesProvider, useService: useDataServices } =
  createServiceContext<DataServices>("DataServices");

export type DataServices = {
  records: (projectId: string, version: number) => RecordService;
};
