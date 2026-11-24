import type { ReactNode } from "react";
import { RequireSession } from "@/features/auth/components/RequireSession";

export default function ProjectsLayout({ children }: { children: ReactNode }) {
  return <RequireSession>{children}</RequireSession>;
}
