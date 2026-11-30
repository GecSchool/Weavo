export type ProjectApiKey = {
  id: string;
  name: string;
  lastUsedAt: string | null;
};
export type NewProjectKey = { id: string; secret: string };
export type ProjectKeyService = {
  list: (signal?: AbortSignal) => Promise<ProjectApiKey[]>;
  create: (name: string) => Promise<NewProjectKey>;
  revoke: (keyId: string) => Promise<void>;
};
