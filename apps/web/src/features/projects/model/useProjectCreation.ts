"use client";

import { useState, type FormEvent } from "react";
import type { NewProject } from "../types/projectApi";
import { emptyProjectInput } from "./projectCreation";
import {
  normalizeProjectInput,
  validateProjectCreation,
  type ProjectCreationErrors,
} from "./projectCreationForm";
import { useProjectCreationRequest } from "./useProjectCreationRequest";

export type { ProjectCreationErrors } from "./projectCreationForm";

export function useProjectCreation(userId: string) {
  const request = useProjectCreationRequest(userId);
  const { attempt, pending } = request;
  const [input, setInput] = useState(() => attempt?.input ?? emptyProjectInput);
  const [errors, setErrors] = useState<ProjectCreationErrors>({
    sourceUrls: [],
  });

  function changeInput(next: NewProject) {
    setInput(next);
    setErrors((current) => ({
      name: next.name === input.name ? current.name : undefined,
      purpose: next.purpose === input.purpose ? current.purpose : undefined,
      sourceUrls: next.sourceUrls.map((url, index) =>
        url === input.sourceUrls[index] ? current.sourceUrls[index] : undefined,
      ),
    }));
  }

  function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (!request.canSubmit()) return;
    const next = normalizeProjectInput(input);
    const fieldErrors = validateProjectCreation(next);
    setInput(next);
    setErrors(fieldErrors);
    if (
      !fieldErrors.name &&
      !fieldErrors.purpose &&
      !fieldErrors.sourceUrls.some(Boolean)
    ) {
      void request.start({
        key: crypto.randomUUID(),
        startedAt: Date.now(),
        input: next,
      });
    }
  }

  const dirty =
    !pending &&
    !attempt &&
    (!!input.name ||
      !!input.purpose ||
      input.emailEnabled ||
      input.sourceUrls.length > 1 ||
      input.sourceUrls.some(Boolean));
  return {
    dirty,
    input,
    setInput: changeInput,
    errors,
    message: request.message,
    attempt,
    expired: request.expired,
    pending,
    submit,
    retry: request.retry,
    discardExpired: request.discardExpired,
  };
}
