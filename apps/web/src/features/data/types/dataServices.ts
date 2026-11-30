import type { ProjectKeyService } from "../types/apiKeys";
import type { RecordService } from "../types/records";

export type DataServices = {
  records: (projectId: string, version: number) => RecordService;
  keys: (projectId: string) => ProjectKeyService;
  origin: string;
};
