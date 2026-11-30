import type { AnalysisField, FieldConnector, SourceRule } from "./analysis";
export type EvidenceSelection = {
  index: number;
  sampleRevision: number | null;
  candidateRevision: number;
};

export type ConnectorSelection = {
  type: "connector";
  sourceId: string;
  fieldName: string;
  connector: FieldConnector;
  evidence?: EvidenceSelection;
};

export type EditorSelection =
  | { type: "field"; field: AnalysisField; existing: boolean }
  | ConnectorSelection
  | { type: "navigation"; rule: SourceRule };
