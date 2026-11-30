import { fieldTypes, type ActiveSchema } from "../types/activeSchema";
import {
  asRecord,
  asString,
  invalidProjectResponse,
  listOf,
  nullableCount,
  nullableString,
} from "./projectResponseValues";

export function readActiveSchema(value: unknown): ActiveSchema {
  const body = asRecord(value);
  const version = nullableCount(body.schema_version);
  if (!version) throw invalidProjectResponse();
  return {
    schemaVersion: version,
    fields: listOf(body.fields, (value) => {
      const field = asRecord(value);
      const type = fieldTypes.find((item) => item === field.type);
      if (!type || typeof field.nullable !== "boolean")
        throw invalidProjectResponse();
      return {
        fieldId: asString(field.field_id),
        displayName: asString(field.display_name),
        apiName: asString(field.api_name),
        type,
        nullable: field.nullable,
        description:
          field.description === undefined
            ? undefined
            : nullableString(field.description),
        displayOrder: nullableCount(field.display_order ?? null),
      };
    }),
  };
}
