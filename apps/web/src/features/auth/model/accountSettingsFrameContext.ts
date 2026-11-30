"use client";

import type { WorkspaceNavigate } from "@/shared/types/WorkspaceNavigation";
import { createContext, type ReactNode } from "react";

export type AccountSettingsFrameProps = {
  children: ReactNode;
  name?: string;
  userId?: string;
  disabled?: boolean;
  hideNavigation?: boolean;
  onNavigate?: WorkspaceNavigate;
};

type RenderAccountSettingsFrame = (
  props: AccountSettingsFrameProps,
) => ReactNode;

export const AccountSettingsFrameContext = createContext<
  RenderAccountSettingsFrame | undefined
>(undefined);
