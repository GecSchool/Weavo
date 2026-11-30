import { isCurrentSessionGeneration } from "./sessionGeneration";
import { useMutation, useQueryClient } from "@tanstack/react-query";
import type { Account } from "../types/account";
import { accountKey } from "./accountQueries";
import { useAuthRuntime } from "./AuthProvider";

export function useUpdateAccountName() {
  const { account, session } = useAuthRuntime();
  const client = useQueryClient();
  return useMutation({
    mutationFn: (name: string) => account.updateName(name),
    onMutate: async (name) => {
      const generation = session.ticket()?.generation;
      await client.cancelQueries({ queryKey: accountKey, exact: true });
      if (!isCurrentSessionGeneration(session, generation)) return;
      const previous = client.getQueryData<Account>(accountKey);
      if (previous) client.setQueryData(accountKey, { ...previous, name });
      return { generation, previous };
    },
    onError: (_error, name, context) => {
      if (
        !context?.previous ||
        !isCurrentSessionGeneration(session, context.generation)
      )
        return;
      const previous = context.previous;
      client.setQueryData<Account>(accountKey, (current) =>
        current?.userId === previous.userId && current.name === name
          ? { ...current, name: previous.name }
          : current,
      );
      void client.invalidateQueries({ queryKey: accountKey, exact: true });
    },
    onSuccess: (updated, _name, context) => {
      if (context && isCurrentSessionGeneration(session, context.generation)) {
        client.setQueryData(accountKey, updated);
      }
    },
  });
}
