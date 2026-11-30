import { RecordFilterHelp } from "./RecordFilterHelp";
import { LoadingTable } from "@/shared/components/LoadingTable";
import { RecordControlButtons } from "./RecordControlButtons";

export function ProjectRecordsPending({ label }: { label: string }) {
  return (
    <>
      <div className="grid gap-3" aria-label="Data controls">
        <div className="flex flex-wrap gap-2">
          <RecordControlButtons />
        </div>
        <RecordFilterHelp />
      </div>
      <LoadingTable label={label} columns={[null, "Source URL", "Collected"]} />
    </>
  );
}
