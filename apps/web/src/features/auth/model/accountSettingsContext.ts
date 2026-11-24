import { createContext, useContext } from "react";
import type { useAccountSettings } from "./useAccountSettings";

export const AccountSettingsContext = createContext<ReturnType<
  typeof useAccountSettings
> | null>(null);

export function useAccountSettingsContext() {
  const account = useContext(AccountSettingsContext);
  if (!account)
    throw new Error("An account settings section requires AccountSettings.");
  return account;
}
