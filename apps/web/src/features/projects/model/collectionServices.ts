"use client";

import { createServiceContext } from "@/shared/model/createServiceContext";
import type { CollectionService } from "../types/collection";

export const {
  Provider: CollectionServiceProvider,
  useService: useCollectionService,
} = createServiceContext<CollectionService>("CollectionService");
