"use client";

import { useWebServices } from "@/features/webServices";
import type { RecordService } from "../types/records";

export type DataServices = {
  records: (projectId: string, version: number) => RecordService;
};

export function useDataServices() {
  const { data } = useWebServices();
  if (!data) throw new Error("Data service is required.");
  return data;
}
