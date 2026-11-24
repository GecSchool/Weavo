import { Button } from "./ui/Button";

export function RetryNotice({
  text,
  retry,
}: {
  text: string;
  retry: () => void;
}) {
  return (
    <div className="grid justify-items-start gap-3" role="alert">
      <p className="m-0 text-body-sm text-destructive">{text}</p>
      <Button variant="outline" onClick={retry}>
        Try again
      </Button>
    </div>
  );
}
