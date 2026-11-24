"use client";

import { useLinkStatus } from "next/link";
import { Spinner } from "@/shared/components/ui/Spinner";

export function ProjectLinkProgress() {
  const { pending } = useLinkStatus();
  return pending ? <Spinner size="sm" label="Opening project page" /> : null;
}
