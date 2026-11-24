"use client";

import { useWebServices } from "@/features/webServices";

export function useProjectService() {
  const { projects } = useWebServices();
  if (!projects) throw new Error("Project service is required.");
  return projects;
}
