import { useState } from "react";
import { useCurrentAccount } from "./useCurrentAccount";
import { useUpdateAccountName } from "./useUpdateAccountName";

export function useAccountProfileForm(enabled: boolean) {
  const profile = useCurrentAccount(enabled);
  const save = useUpdateAccountName();
  const [draft, setDraft] = useState<string>();
  const [saved, setSaved] = useState(false);
  const name = draft ?? profile.data?.name ?? "";
  const normalized = name.trim();
  const valid = normalized.length >= 1 && normalized.length <= 50;
  const changed = normalized !== profile.data?.name;
  const canSave = Boolean(profile.data) && valid && changed;

  return {
    data: profile.data,
    loading: profile.isPending,
    failed: profile.isError,
    retry: () => void profile.refetch(),
    name,
    valid,
    saved,
    savePending: save.isPending,
    saveFailed: save.isError,
    canSave,
    dirty: enabled && Boolean(profile.data) && (changed || save.isPending),
    changeName(value: string) {
      setDraft(value);
      setSaved(false);
      save.reset();
    },
    saveName() {
      if (!canSave) return;
      save.mutate(normalized, {
        onSuccess: () => {
          setDraft(undefined);
          setSaved(true);
        },
      });
    },
  };
}
