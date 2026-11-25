import { CopyAction } from "./CopyAction";

export function CopyableCode({
  text,
  label,
  copyValue = text,
}: {
  text: string;
  label: string;
  copyValue?: string;
}) {
  return (
    <div className="grid min-w-0 grid-cols-[minmax(0,1fr)_auto] items-start gap-x-2 gap-y-1 rounded-md bg-secondary px-3 py-2">
      <pre
        className="m-0 min-w-0 overflow-x-auto whitespace-pre rounded-sm py-1.5 font-code text-code-sm"
        tabIndex={0}
        aria-label={label}
      >
        <code>{text}</code>
      </pre>
      <CopyAction key={copyValue} value={copyValue} label={`Copy ${label}`} />
    </div>
  );
}
