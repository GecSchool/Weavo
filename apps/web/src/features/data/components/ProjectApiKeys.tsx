"use client";

import {
  divider,
  muted,
  sectionTitle,
} from "@/shared/components/workspaceStyles";
import { readableDate } from "@/shared/model/readableDate";
import { LoadingTable } from "@/shared/components/LoadingTable";
import { RetryNotice } from "@/shared/components/RetryNotice";
import { Table } from "@/shared/components/ui/Table";
import { Button } from "@/shared/components/ui/Button";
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
        <section className="grid gap-3" aria-label="API keys">
          <div className="flex flex-wrap items-center justify-between gap-2">
            <h2 className={sectionTitle}>API keys</h2>
            <Button
              variant="outline"
              disabled={blocked || !keys.ready}
              onClick={openCreate}
            >
              Create key
            </Button>
          </div>
          <p className="m-0 text-body-xs text-muted-foreground">
            Read-only keys. Each key is limited to 60 requests per minute.
          </p>
          {keys.failed ? (
            <RetryNotice
              text="We couldn’t load the API keys."
              retry={management.retryKeys}
            />
          ) : keys.loading ? (
            <LoadingTable
              label="Loading API keys…"
              columns={["Key name", "Last used", ""]}
            />
          ) : !keys.data?.length ? (
            <p className={muted}>No API keys have been created.</p>
          ) : (
            <Table variant="plain">
              <thead className="text-body-xs text-muted-foreground">
                <tr>
                  <th className="py-3 font-normal" scope="col">
                    Key name
                  </th>
                  <th className="py-3 font-normal" scope="col">
                    Last used
                  </th>
                  <th scope="col">
                    <span className="sr-only">Actions</span>
                  </th>
                </tr>
              </thead>
              <tbody>
                {keys.data.map((key) => (
                  <tr key={key.id} className={divider}>
                    <th className="break-all py-4 pr-3 font-medium" scope="row">
                      {key.name}
                    </th>
                    <td className="py-4 text-muted-foreground">
                      {key.lastUsedAt
                        ? readableDate(key.lastUsedAt)
                        : "Unknown"}
                    </td>
                    <td className="text-right">
                      <Button
                        size="sm"
                        variant="ghost"
                        aria-label={`Revoke ${key.name}`}
                        onClick={() => openRevoke(key)}
                      >
                        Revoke
                      </Button>
                    </td>
                  </tr>
                ))}
              </tbody>
            </Table>
          )}
          {keyNotice && (
            <p role="status" className={muted}>
              {keyNotice}
            </p>
          )}
          <p className="m-0 text-body-xs text-muted-foreground">
            A key secret is shown only when the key is created. To rotate a key,
            create the replacement, update your integration, then revoke the old
            key.
          </p>
        </section>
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
