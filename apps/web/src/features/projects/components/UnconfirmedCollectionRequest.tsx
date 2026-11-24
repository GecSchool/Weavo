import { Button } from "@/shared/components/ui/Button";

export function UnconfirmedCollectionRequest({
  request,
  refresh,
  refreshing,
}: {
  request: "collection" | "recheck";
  refresh: () => void;
  refreshing: boolean;
}) {
  return (
    <div className="grid justify-items-start gap-3" role="alert">
      <p className="m-0 text-body-sm text-destructive">
        We couldn’t confirm whether{" "}
        {request === "recheck" ? "a recheck" : "collection"} was requested.
        Check project activity before sending another request.
      </p>
      <Button variant="outline" disabled={refreshing} onClick={refresh}>
        {refreshing ? "Refreshing activity…" : "Refresh activity"}
      </Button>
    </div>
  );
}
