import { createServiceContext } from "@/shared/model/createServiceContext";
import type { useAccountSettings } from "./useAccountSettings";

type AccountSettings = ReturnType<typeof useAccountSettings>;

export const {
  Provider: AccountProfileProvider,
  useService: useAccountProfileSettings,
} = createServiceContext<AccountSettings["profile"]>("Account profile");

export const {
  Provider: AccountSessionProvider,
  useService: useAccountSessionSettings,
} = createServiceContext<AccountSettings["session"]>("Account session");

export const {
  Provider: AccountWithdrawalProvider,
  useService: useAccountWithdrawalSettings,
} = createServiceContext<AccountSettings["deletion"]>("Account withdrawal");
