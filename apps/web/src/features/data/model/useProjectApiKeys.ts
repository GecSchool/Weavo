"use client";

import {
  isCanceledRequest,
  isHttpStatus,
  isRejectedRequest,
} from "@/shared/model/apiFailure";
import { apiKeyListOptions, projectApiKeysKey } from "./apiKeyQueries";
import { useDataServices } from "./dataServices";

import { useProjectPageContext } from "@/features/projects/model/projectPageContext";
import { useState } from "react";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { ApiError } from "@/shared/types/ApiError";
import type { ProjectApiKey } from "../types/apiKeys";

type RevocationResult = "revoked" | "listed" | "absent" | "unconfirmed";

function mayHaveApplied(error: unknown) {
  return !isCanceledRequest(error) && !isRejectedRequest(error);
}

function useProjectApiKeyList(projectId: string, enabled: boolean) {
  const { keys } = useDataServices();
  const service = keys(projectId);
  return useQuery({
    ...apiKeyListOptions(service, projectId),
    enabled,
  });
}

function useProjectApiKeyActions(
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

export function useProjectApiKeyAccess(projectId: string) {
  const { project } = useProjectPageContext();
  const keys = useProjectApiKeyList(projectId, project.isSuccess);
  return {
    keys: {
      data: keys.data,
      ready: keys.isSuccess,
      loading: keys.isPending,
      failed: keys.isError,
      retry: () => void keys.refetch(),
      refresh: async () => (await keys.refetch({ throwOnError: true })).data,
    },
    visible: project.isSuccess,
    blocked:
      isHttpStatus(project.error, 401, 403, 404) ||
      isHttpStatus(keys.error, 401, 403, 404),
  };
}

export function useProjectApiKeyManagement(
  projectId: string,
  keys: ReturnType<typeof useProjectApiKeyAccess>["keys"],
) {
  const [secret, setSecret] = useState<string>();
  const api = useProjectApiKeyActions(projectId, keys.refresh, setSecret);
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
    setSecret(undefined);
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
    retryKeys: keys.retry,
    creating,
    revoking,
    keyNotice,
    openCreate,
    closeCreate,
    openRevoke,
    closeRevoke: () => setRevoking(undefined),
    secret,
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
