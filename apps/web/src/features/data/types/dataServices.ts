import type { RecordService } from "../types/records";

export type DataServices = {
  records: (projectId: string, version: number) => RecordService;
};
