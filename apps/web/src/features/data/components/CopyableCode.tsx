import { Skeleton } from "@/shared/components/ui/Skeleton";
import { CopyAction } from "./CopyAction";

export function CopyableCode({
  text,
  label,
  copyValue = text,
  pendingPrefix,
  multiline,
  wrap,
}: {
  text?: string;
  label: string;
  copyValue?: string;
  pendingPrefix?: string;
  multiline?: boolean;
  wrap?: boolean;
}) {
  const codeStyle = `m-0 min-w-0 overflow-x-auto rounded-sm py-1.5 font-code text-code-sm ${
    wrap ? "whitespace-pre-wrap wrap-anywhere" : "whitespace-pre"
  }`;
  const marker = (
    <Skeleton
      variant="text"
      className="inline-block w-2/3 align-middle sm:w-64"
    />
  );
  return (
    <div className="grid min-w-0 grid-cols-[minmax(0,1fr)_auto] items-start gap-x-2 gap-y-1 rounded-md bg-secondary px-3 py-2">
      {text === undefined ? (
        <div className={codeStyle} aria-hidden="true">
          <code>{pendingPrefix}</code>
          {multiline ? <div className="pl-3">{marker}</div> : marker}
        </div>
      ) : (
        <pre className={codeStyle} tabIndex={0} aria-label={label}>
          <code>{text}</code>
        </pre>
      )}
      <CopyAction key={copyValue} value={copyValue} label={`Copy ${label}`} />
    </div>
  );
}
