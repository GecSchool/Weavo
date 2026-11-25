"use client";

import { publicListUrl } from "./projectSourceUrl";
import { useStartInitialAnalysis } from "./useStartInitialAnalysis";
import { useProjectService } from "./projectServices";
import { useMutation, useQueryClient } from "@tanstack/react-query";
import { useRouter } from "next/navigation";
import { useRef, useState, type FormEvent } from "react";
import type { NewProject } from "../types/projectApi";
import {
  creationStorage,
  isConfirmedCreationFailure,
  isCreationRetryExpired,
  readCreationAttempt,
  writeCreationAttempt,
  type CreationAttempt,
} from "./projectCreation";
import { analysisHref } from "./projectLinks";
import { projectsKey } from "./projectQueries";

const empty: NewProject = {
  name: "",
  purpose: "",
  sourceUrls: [""],
  emailEnabled: false,
};
type FieldErrors = {
  name?: string;
  purpose?: string;
  sourceUrls: (string | undefined)[];
};

function validate(input: NewProject): FieldErrors {
  const seen = new Set<string>();
  return {
    name: input.name ? undefined : "Enter a project name.",
    purpose: input.purpose ? undefined : "Describe what you want to collect.",
    sourceUrls: input.sourceUrls.map((source) => {
      const url = publicListUrl(source);
      if (!url) return "Enter a public HTTP or HTTPS URL.";
      if (seen.has(url)) return "This URL is already listed.";
      seen.add(url);
    }),
  };
}

export function useProjectCreation(userId: string) {
  const service = useProjectService();
  const queryClient = useQueryClient();
  const router = useRouter();
  const [attempt, setAttempt] = useState(() =>
    readCreationAttempt(creationStorage(), userId),
  );
  const [input, setInput] = useState(() => attempt?.input ?? empty);
  const [errors, setErrors] = useState<FieldErrors>({ sourceUrls: [] });
  const [message, setMessage] = useState("");
  const busy = useRef(false);
  const create = useMutation({
    mutationFn: (current: CreationAttempt) =>
      current.projectId
        ? Promise.resolve({ projectId: current.projectId })
        : service.create(current.input, current.key),
    onSuccess: (_result, current) => {
      if (!current.projectId)
        void queryClient.invalidateQueries({
          queryKey: projectsKey,
          exact: true,
        });
    },
  });
  const analyze = useStartInitialAnalysis(service, userId);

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

  function remember(current: CreationAttempt | null) {
    writeCreationAttempt(creationStorage(), userId, current);
    setAttempt(current);
  }

  async function start(current: CreationAttempt) {
    if (busy.current) return;
    if (isCreationRetryExpired(current)) {
      setMessage(
        "The request is past the safe retry window. Check your project list before starting again.",
      );
      return;
    }
    busy.current = true;
    setMessage("");
    remember(current);
    try {
      let projectId: string;
      try {
        ({ projectId } = await create.mutateAsync(current));
      } catch (error) {
        const rejected = isConfirmedCreationFailure(error);
        if (rejected) remember(null);
        setMessage(
          rejected
            ? "Control could not create the project. Check the details and try again."
            : "We couldn’t confirm project creation. Retry to check the same request.",
        );
        return;
      }
      remember({ ...current, projectId });
      try {
        const analysisId = await analyze.mutateAsync(projectId);
        remember(null);
        router.push(analysisHref(projectId, analysisId));
      } catch {
        setMessage(
          "Your project was created. You can start analysis again without creating another project.",
        );
      }
    } finally {
      busy.current = false;
    }
  }

  function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (attempt) return;
    const next = {
      ...input,
      name: input.name.trim(),
      purpose: input.purpose.trim(),
      sourceUrls: input.sourceUrls.map((url) => url.trim()),
    };
    const fieldErrors = validate(next);
    setErrors(fieldErrors);
    if (
      !fieldErrors.name &&
      !fieldErrors.purpose &&
      !fieldErrors.sourceUrls.some(Boolean)
    ) {
      void start({
        key: crypto.randomUUID(),
        startedAt: Date.now(),
        input: next,
      });
    }
  }

  const dirty =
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
    message,
    attempt,
    expired: attempt ? isCreationRetryExpired(attempt) : false,
    pending: create.isPending || analyze.isPending,
    submit,
    retry: () => {
      if (attempt) void start(attempt);
    },
    discardExpired: () => {
      if (attempt && isCreationRetryExpired(attempt)) {
        remember(null);
        setMessage("");
      }
    },
  };
}
