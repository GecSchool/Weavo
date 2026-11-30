"use client";

import type { ReactNode } from "react";
import { useCurrentAccount } from "@/features/auth/model/useCurrentAccount";
import { Button } from "@/shared/components/ui/Button";
import { CreateProjectLayout } from "./CreateProjectLayout";
import { CreateProjectPending } from "./CreateProjectPending";
import { CreateProjectWorkspace } from "./CreateProjectWorkspace";
const note = "m-0 text-body-xs leading-body-xs text-muted-foreground";

export function CreateProject({ children }: { children: ReactNode }) {
  const viewer = useCurrentAccount();
  if (viewer.data)
    return (
      <CreateProjectWorkspace
        key={viewer.data.userId}
        userId={viewer.data.userId}
        name={viewer.data.name}
        intro={children}
      />
    );
  if (viewer.isPending)
    return (
      <CreateProjectPending intro={children} label="Loading your account…" />
    );
  return (
    <CreateProjectLayout intro={children}>
      {viewer.isError && (
        <div className="grid justify-items-start gap-3">
          <p role="alert" className={note}>
            We couldn’t load your account.
          </p>
          <Button variant="outline" onClick={() => void viewer.refetch()}>
            Try again
          </Button>
        </div>
      )}
    </CreateProjectLayout>
  );
}
