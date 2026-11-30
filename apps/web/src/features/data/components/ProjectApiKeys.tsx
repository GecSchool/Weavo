"use client";

import { muted } from "@/shared/components/workspaceStyles";
import { RetryNotice } from "@/shared/components/RetryNotice";
import { ApiKeysSectionFrame } from "./ApiKeysSectionFrame";
import { ApiKeysTable } from "./ApiKeysTable";
import {
  useProjectApiKeyManagement,
  type useProjectApiKeyAccess,
} from "../model/useProjectApiKeys";
import { CreateKeyDialog } from "./CreateKeyDialog";
import { NewKeyDialog } from "./NewKeyDialog";
import { RevokeKeyDialog } from "./RevokeKeyDialog";

export function ProjectApiKeys({
  projectId,
  visible,
  blocked,
  keys,
}: {
  projectId: string;
  visible: boolean;
  blocked: boolean;
  keys: ReturnType<typeof useProjectApiKeyAccess>["keys"];
}) {
  const management = useProjectApiKeyManagement(projectId, keys);
  const { creating, revoking, keyNotice, openCreate, closeCreate, openRevoke } =
    management;
  return (
    <>
      {visible && (
        <ApiKeysSectionFrame
          onCreate={!blocked && keys.ready ? openCreate : undefined}
        >
          {keys.failed ? (
            <RetryNotice
              text="We couldn’t load the API keys."
              retry={management.retryKeys}
            />
          ) : keys.loading ? (
            <ApiKeysTable loading />
          ) : !keys.data?.length ? (
            <p className={muted}>No API keys have been created.</p>
          ) : (
            <ApiKeysTable items={keys.data} onRevoke={openRevoke} />
          )}
          {keyNotice && (
            <p role="status" className={muted}>
              {keyNotice}
            </p>
          )}
        </ApiKeysSectionFrame>
      )}
      {!blocked &&
        creating &&
        (management.secret ? (
          <NewKeyDialog secret={management.secret} close={closeCreate} />
        ) : (
          <CreateKeyDialog
            busy={management.createPending}
            failed={management.createFailed}
            unconfirmed={management.createUnconfirmed}
            close={closeCreate}
            create={management.createKey}
          />
        ))}
      {!blocked && revoking && (
        <RevokeKeyDialog
          name={revoking.name}
          busy={management.revokePending}
          checkRequired={management.revocationUnconfirmed}
          checking={management.checkingRevocation}
          error={management.revocationError}
          close={management.closeRevoke}
          submit={management.submitRevocation}
        />
      )}
    </>
  );
}
