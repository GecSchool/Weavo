"use client";

import { useWebServices } from "@/features/webServices";

export function useDataServices() {
  const { data } = useWebServices();
  if (!data) throw new Error("Data service is required.");
  return data;
}
