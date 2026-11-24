"use client";

import { useWebServices } from "@/features/webServices";
import type { ProjectKeyService } from "../types/apiKeys";
import type { RecordService } from "../types/records";

export type DataServices = {
  records: (projectId: string, version: number) => RecordService;
  keys: (projectId: string) => ProjectKeyService;
  origin: string;
};

export function useDataServices() {
  const { data } = useWebServices();
  if (!data) throw new Error("Data service is required.");
  return data;
}
