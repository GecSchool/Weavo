import { useState, type FormEvent } from "react";

export function useApiKeyForm({
  busy,
  unconfirmed,
  create,
}: {
  busy: boolean;
  unconfirmed: boolean;
  create: (name: string) => void;
}) {
  const [name, setName] = useState("");
  const normalized = name.trim();
  const canSubmit = !busy && !unconfirmed && !!normalized;

  function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (canSubmit) create(normalized);
  }

  return { name, setName, canSubmit, submit };
}
