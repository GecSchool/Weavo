"use client";

import { useCurrentAccount } from "@/features/auth/model/useCurrentAccount";
import { ProjectsHeader } from "./ProjectsHeader";

export function ProjectIndexHeader() {
  const viewer = useCurrentAccount();
  return <ProjectsHeader name={viewer.data?.name} />;
}
