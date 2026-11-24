import { createContext, useContext } from "react";
import type { useAccountSettings } from "./useAccountSettings";

export const AccountSettingsContext = createContext<ReturnType<
  typeof useAccountSettings
> | null>(null);

type Section = "profile" | "session" | "deletion";

export function useAccountSettingsContext<Key extends Section>(section: Key) {
  const account = useContext(AccountSettingsContext);
  if (!account)
    throw new Error("An account settings section requires AccountSettings.");
  return account[section];
}
