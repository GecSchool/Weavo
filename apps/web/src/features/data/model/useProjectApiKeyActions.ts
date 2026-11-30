import { isCanceledRequest, mayHaveApplied } from "@/shared/model/apiFailure";
import { ApiError } from "@/shared/types/ApiError";
import { useMutation, useQueryClient } from "@tanstack/react-query";
import type { ProjectApiKey } from "../types/apiKeys";
import { projectApiKeysKey } from "./apiKeyQueries";
import { useDataServices } from "./dataServices";

type RevocationResult = "revoked" | "listed" | "absent" | "unconfirmed";

export function useProjectApiKeyActions(
  projectId: string,
  refreshKeys: () => Promise<ProjectApiKey[] | undefined>,
  revealSecret: (secret: string) => void,
) {
  const { keys } = useDataServices();
  const service = keys(projectId);
  const query = useQueryClient();
  const key = projectApiKeysKey(projectId);
  const create = useMutation({
    mutationFn: async (name: string) => {
      const result = await service.create(name);
      revealSecret(result.secret);
      return result.id;
    },
    onSettled: (_, error) =>
      !error || mayHaveApplied(error)
        ? query.invalidateQueries({ queryKey: key })
        : undefined,
  });
  const revoke = useMutation({
    mutationFn: async ({
      id,
      check,
    }: {
      id: string;
      check: boolean;
    }): Promise<RevocationResult> => {
      if (!check) {
        try {
          await service.revoke(id);
          return "revoked";
        } catch (error) {
          if (
            !mayHaveApplied(error) &&
            !(error instanceof ApiError && error.status === 404)
          ) {
            throw error;
          }
        }
      }
      try {
        const data = await refreshKeys();
        if (!data) return "unconfirmed";
        return data.some((entry) => entry.id === id) ? "listed" : "absent";
      } catch (error) {
        if (isCanceledRequest(error)) throw error;
        return "unconfirmed";
      }
    },
    onSuccess: (result, { id }) => {
      if (result !== "revoked") return;
      if (query.getQueryState(key)?.status === "success") {
        query.setQueryData<ProjectApiKey[]>(key, (previous) =>
          previous?.filter((item) => item.id !== id),
        );
      }
      void query.invalidateQueries({ queryKey: key });
    },
  });
  return {
    create,
    createUnconfirmed: create.isError && mayHaveApplied(create.error),
    revoke,
  };
}
