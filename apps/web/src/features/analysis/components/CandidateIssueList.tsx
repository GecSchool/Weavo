import type { CandidateIssue } from "../types/analysis";

export function CandidateIssueList({
  issues,
  id,
}: {
  issues: CandidateIssue[];
  id?: string;
}) {
  if (issues.length === 0) return null;
  return (
    <div role="alert">
      <ul className="m-0 grid gap-1 pl-5 text-body-sm text-destructive">
        {issues.map(({ path, message }, index) => (
          <li key={`${path}-${index}`} id={id ? `${id}-${index}` : undefined}>
            {message}
          </li>
        ))}
      </ul>
    </div>
  );
}
