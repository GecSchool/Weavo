import { Table } from "@/shared/components/ui/Table";
import { formatScalarValue } from "@/shared/model/formatScalarValue";
import type { AnalysisField, AnalysisSource } from "../types/analysis";

export function SourceSampleTable({
  source,
  fields,
}: {
  source: AnalysisSource;
  fields: AnalysisField[];
}) {
  return (
    <Table variant="lined">
      <caption className="sr-only">Sample values by field</caption>
      <thead className="text-body-xs text-muted-foreground">
        <tr>
          <th scope="col" className="text-left font-normal">
            Sample
          </th>
          {fields.map((field) => (
            <th
              key={field.field_id}
              scope="col"
              className="text-left font-normal"
            >
              {field.display_name}
            </th>
          ))}
        </tr>
      </thead>
      <tbody>
        {source.samples.map((sample) => {
          const values = new Map(
            sample.fields.map((field) => [field.field_id, field]),
          );
          return (
            <tr key={sample.sample_index}>
              <th scope="row" className="text-left font-normal">
                {sample.sample_index + 1}
              </th>
              {fields.map((field) => {
                const value = values.get(field.field_id);
                return (
                  <td className="max-w-64 break-words" key={field.field_id}>
                    {!value || value.status === "ABSENT"
                      ? "Not present"
                      : value.status === "FAILED"
                        ? "Unavailable"
                        : formatScalarValue(value.value)}
                  </td>
                );
              })}
            </tr>
          );
        })}
      </tbody>
    </Table>
  );
}
