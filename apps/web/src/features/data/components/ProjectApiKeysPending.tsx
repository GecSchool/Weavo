import { ApiKeysSectionFrame } from "./ApiKeysSectionFrame";
import { ApiKeysTable } from "./ApiKeysTable";

export function ProjectApiKeysPending() {
  return (
    <ApiKeysSectionFrame>
      <ApiKeysTable loading />
    </ApiKeysSectionFrame>
  );
}
