import { Button } from "@/shared/components/ui/Button";
import { Table } from "@/shared/components/ui/Table";
import { sampleDisplayValue } from "../model/analysisReviewData";
import type { AnalysisField, AnalysisSource } from "../types/analysis";

export function SourceSampleTable({
  source,
  label,
  fields,
  onOpenIssue,
}: {
  source: AnalysisSource;
  label: string;
  fields: AnalysisField[];
  onOpenIssue: (sampleIndex: number, fieldId: string) => void;
}) {
  return (
    <div className="grid min-w-0 gap-2">
      <h3 className="m-0 wrap-anywhere text-body-sm font-normal text-muted-foreground">
        Source: {label}
      </h3>
      <Table
        variant="plain"
        className="table-fixed border-separate border-spacing-0 [&_tr>*]:border-0 [&_tr>*]:border-b [&_tr>*]:border-solid [&_tr>*]:border-border"
      >
        <caption className="sr-only">Sample values from {label}</caption>
        <colgroup>
          {fields.map(({ field_id }, index) => (
            <col key={field_id} className={index === 0 ? "w-60" : "w-44"} />
          ))}
        </colgroup>
        <thead className="text-body-xs text-muted-foreground">
          <tr>
            {fields.map((field) => (
              <th
                key={field.field_id}
                scope="col"
                className="px-3 py-3 text-left font-normal"
              >
                <span className="line-clamp-2 wrap-anywhere">
                  {field.display_name}
                </span>
              </th>
            ))}
          </tr>
        </thead>
        <tbody>
          {source.samples.map((sample) => {
            const sampleFields = new Map(
              sample.fields.map((result) => [result.field_id, result]),
            );
            return (
              <tr key={sample.sample_index} className="h-16">
                {fields.map((field) => {
                  const result = sampleFields.get(field.field_id);
                  return (
                    <td key={field.field_id} className="px-3">
                      <span className="block truncate">
                        {sampleDisplayValue(result)}
                      </span>
                      {result?.status === "FAILED" && (
                        <Button
                          variant="link"
                          size="sm"
                          className="px-0"
                          aria-label={`View details for ${field.display_name}, sample ${sample.sample_index + 1} from ${label}`}
                          aria-haspopup="dialog"
                          onClick={() =>
                            onOpenIssue(sample.sample_index, field.field_id)
                          }
                        >
                          View details
                        </Button>
                      )}
                    </td>
                  );
                })}
              </tr>
            );
          })}
        </tbody>
      </Table>
    </div>
  );
}
