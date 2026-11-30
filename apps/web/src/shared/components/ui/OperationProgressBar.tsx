export function OperationProgressBar() {
  return (
    <div
      aria-hidden="true"
      className="h-1 overflow-hidden rounded-full bg-border"
    >
      <div className="h-full w-1/3 rounded-full bg-primary motion-safe:animate-operation-progress" />
    </div>
  );
}
