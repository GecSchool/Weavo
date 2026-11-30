import { Button } from "@/shared/components/ui/Button";

export function RecordControlButtons({
  sortLabel = "Record ID",
  descending,
  onFilter,
  onSort,
  onFields,
  showFields = true,
}: {
  sortLabel?: string;
  descending?: boolean;
  onFilter?: () => void;
  onSort?: () => void;
  onFields?: () => void;
  showFields?: boolean;
}) {
  return (
    <>
      <Button variant="outline" onClick={onFilter} disabled={!onFilter}>
        Add filter
      </Button>
      <Button
        variant="outline"
        className="min-w-0 max-w-full"
        title={`Sort: ${sortLabel}`}
        onClick={onSort}
        disabled={!onSort}
      >
        <span className="truncate">Sort: {sortLabel}</span>{" "}
        <span className="shrink-0">{descending ? "↓" : "↑"}</span>
      </Button>
      {showFields && (
        <Button variant="ghost" onClick={onFields} disabled={!onFields}>
          Fields
        </Button>
      )}
    </>
  );
}
