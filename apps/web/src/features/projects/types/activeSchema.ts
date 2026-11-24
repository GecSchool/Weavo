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
  schema_version: number;
  fields: {
    field_id: string;
    display_name: string;
    api_name: string;
    type: FieldType;
    nullable: boolean;
    description?: string | null;
    display_order?: number | null;
  }[];
};
