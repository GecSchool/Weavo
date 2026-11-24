import { Spinner } from "./ui/Spinner";
import { muted } from "./workspaceStyles";

export function LoadingNotice({ children }: { children: string }) {
  return (
    <p className={muted} role="status">
      <Spinner decorative className="mr-2" />
      {children}
    </p>
  );
}
