"use client";

import type { ReactNode } from "react";
import {
  AccountSettingsFrameContext,
  type AccountSettingsFrameProps,
} from "@/features/auth/model/accountSettingsFrameContext";
import { AccountProjectWorkspace } from "@/features/projects/components/AccountProjectWorkspace";

function renderProjectFrame(props: AccountSettingsFrameProps) {
  return <AccountProjectWorkspace {...props} />;
}

export default function AccountSettingsLayout({
  children,
}: {
  children: ReactNode;
}) {
  return (
    <AccountSettingsFrameContext.Provider value={renderProjectFrame}>
      {children}
    </AccountSettingsFrameContext.Provider>
  );
}
