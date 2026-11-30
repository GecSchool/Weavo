import type { ReactNode } from "react";
import { emptyProjectInput } from "../model/projectCreation";
import { CreateProjectFields } from "./CreateProjectFields";
import { CreateProjectHeading } from "./CreateProjectHeading";
import { CreateProjectLayout } from "./CreateProjectLayout";

export function CreateProjectPending({
  label,
  intro = <CreateProjectHeading />,
}: {
  label: string;
  intro?: ReactNode;
}) {
  return (
    <CreateProjectLayout intro={intro} accountPending>
      <p className="sr-only" role="status">
        {label}
      </p>
      <div className="grid gap-6" aria-busy="true">
        <CreateProjectFields input={emptyProjectInput} disabled />
      </div>
    </CreateProjectLayout>
  );
}
