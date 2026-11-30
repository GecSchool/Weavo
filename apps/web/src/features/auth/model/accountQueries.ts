import { queryOptions } from "@tanstack/react-query";
import type { AccountService } from "../types/account";

export const accountKey = ["account", "me"] as const;

export function currentAccountOptions(
  account: Pick<AccountService, "getAccount">,
) {
  return queryOptions({
    queryKey: accountKey,
    queryFn: ({ signal }) => account.getAccount(signal),
    staleTime: 30_000,
  });
}
