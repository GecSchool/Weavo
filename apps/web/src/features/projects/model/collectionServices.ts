"use client";

import { useWebServices } from "@/features/webServices";

export function useCollectionService() {
  const { collection } = useWebServices();
  if (!collection) throw new Error("Collection service is required.");
  return collection;
}
