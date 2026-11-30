import { Alert, AlertDescription, AlertTitle } from "./ui/Alert";
import { Button } from "./ui/Button";

export function RefreshNotice({
  title,
  description,
  action,
  refreshing,
  refresh,
}: {
  title: string;
  description: string;
  action: string;
  refreshing: boolean;
  refresh: () => void;
}) {
  return (
    <Alert variant="destructive" role="alert">
      <AlertTitle>{title}</AlertTitle>
      <AlertDescription>
        <p>{description}</p>
        <Button variant="outline" onClick={refresh} disabled={refreshing}>
          {refreshing ? "Reloading…" : action}
        </Button>
      </AlertDescription>
    </Alert>
  );
}
