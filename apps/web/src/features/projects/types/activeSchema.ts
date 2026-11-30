export const fieldTypes = [
  "string",
  "number",
  "boolean",
  "date",
  "datetime",
  "url",
] as const;
export type FieldType = (typeof fieldTypes)[number];

export type ActiveSchema = {
  schemaVersion: number;
  fields: {
    fieldId: string;
    displayName: string;
    apiName: string;
    type: FieldType;
    nullable: boolean;
    description?: string | null;
    displayOrder?: number | null;
  }[];
};
