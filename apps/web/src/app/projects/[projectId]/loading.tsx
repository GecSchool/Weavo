"use client";

import { usePathname } from "next/navigation";
import { ProjectRoutePending } from "@/app/projects/ProjectRoutePending";

export default function Loading() {
  return (
    <ProjectRoutePending
      pathname={usePathname()}
      label="Loading project page…"
    />
  );
}
