"use client";

import { useProjectDetails } from "@/features/projects/model/useProjectDetails";
import { useState } from "react";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { useWebRuntime } from "@/features/auth/model/AuthProvider";
import { ApiError } from "@/shared/types/ApiError";
import { createApiKeyService } from "../services/apiKeyService";
import type { ProjectApiKey } from "../types/apiKeys";

type RevocationResult = "revoked" | "listed" | "absent" | "unconfirmed";

function mayHaveApplied(error: unknown) {
  return (
    !(error instanceof ApiError) ||
    (error.kind !== "canceled" &&
      (error.status === undefined ||
        error.status === 408 ||
        error.status >= 500))
  );
}

export function useProjectApiKeyList(projectId: string, enabled: boolean) {
  const { clients } = useWebRuntime();
  const service = createApiKeyService(clients.data, projectId);
  return useQuery({
    queryKey: projectApiKeysKey(projectId),
    queryFn: ({ signal }) => service.list(signal),
    enabled,
  });
}

function projectApiKeysKey(projectId: string) {
  return ["projects", projectId, "api-keys"] as const;
}

export function useProjectApiKeyActions(
  projectId: string,
  refreshKeys: () => Promise<ProjectApiKey[] | undefined>,
) {
  const { clients } = useWebRuntime();
  const service = createApiKeyService(clients.data, projectId);
  const query = useQueryClient();
  const key = projectApiKeysKey(projectId);
  const [secret, setSecret] = useState<string>();
  const create = useMutation({
    mutationFn: async (name: string) => {
      const result = await service.create(name);
      setSecret(result.secret);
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
        if (error instanceof ApiError && error.kind === "canceled") throw error;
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
    secret,
    discardSecret: () => setSecret(undefined),
  };
}

function keyAccessLost(error: unknown) {
  return (
    error instanceof ApiError &&
    (error.status === 401 || error.status === 403 || error.status === 404)
  );
}

export function useProjectApiKeyAccess(projectId: string) {
  const project = useProjectDetails(projectId);
  const keys = useProjectApiKeyList(projectId, project.isSuccess);
  return {
    keys,
    visible: project.isSuccess,
    blocked: keyAccessLost(project.error) || keyAccessLost(keys.error),
  };
}

export function useProjectApiKeyManagement(
  projectId: string,
  keys: ReturnType<typeof useProjectApiKeyList>,
) {
  const api = useProjectApiKeyActions(projectId, async () => {
    const { data } = await keys.refetch({ throwOnError: true });
    return data;
  });
  const [creating, setCreating] = useState(false);
  const [revoking, setRevoking] = useState<ProjectApiKey>();
  const [keyNotice, setKeyNotice] = useState("");
  const revocationUnconfirmed = api.revoke.data === "unconfirmed";
  const openCreate = () => {
    api.create.reset();
    setCreating(true);
  };
  const closeCreate = () => {
    setCreating(false);
    api.discardSecret();
  };
  const openRevoke = (key: ProjectApiKey) => {
    if (!revocationUnconfirmed || api.revoke.variables?.id !== key.id)
      api.revoke.reset();
    setKeyNotice("");
    setRevoking(key);
  };

  function submitRevocation() {
    if (!revoking) return;
    api.revoke.mutate(
      { id: revoking.id, check: revocationUnconfirmed },
      {
        onSuccess: (result) => {
          if (result === "revoked")
            setKeyNotice(`${revoking.name} was revoked.`);
          else if (result === "absent")
            setKeyNotice(`${revoking.name} is no longer in the key list.`);
          else return;
          setRevoking(undefined);
        },
      },
    );
  }

  const revocationError = revocationUnconfirmed
    ? "Revocation could not be confirmed. Check the key status before retrying."
    : api.revoke.data === "listed"
      ? "Revocation could not be confirmed. The key is still listed."
      : api.revoke.isError
        ? "The service rejected the revocation request."
        : undefined;

  return {
    keys,
    retryKeys: () => void keys.refetch(),
    creating,
    revoking,
    keyNotice,
    openCreate,
    closeCreate,
    openRevoke,
    closeRevoke: () => setRevoking(undefined),
    secret: api.secret,
    createKey: (name: string) => api.create.mutate(name),
    createPending: api.create.isPending,
    createFailed: api.create.isError,
    createUnconfirmed: api.createUnconfirmed,
    revokePending: api.revoke.isPending,
    revocationUnconfirmed,
    checkingRevocation: api.revoke.isPending && !!api.revoke.variables?.check,
    revocationError,
    submitRevocation,
  };
}
