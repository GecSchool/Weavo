"use client";

import type { ReactNode } from "react";
import { useCurrentAccount } from "@/features/auth/model/useCurrentAccount";
import { ProjectsHeader } from "./ProjectsHeader";
import { ProjectIndexAccount } from "../model/projectIndexAccount";

export function ProjectIndexHeader({ children }: { children: ReactNode }) {
  const account = useCurrentAccount();
  return (
    <>
      <ProjectsHeader name={account.data?.name} />
      <ProjectIndexAccount.Provider value={account.data?.userId}>
        {children}
      </ProjectIndexAccount.Provider>
    </>
  );
}
