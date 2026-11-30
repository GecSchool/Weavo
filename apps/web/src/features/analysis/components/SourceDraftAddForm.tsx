"use client";

import { useId, useState, type Ref } from "react";
import type { ProjectSource } from "@/features/projects/types/projectApi";
import { Button } from "@/shared/components/ui/Button";
import { FormField } from "@/shared/components/ui/FormField";
import { IconButton } from "@/shared/components/ui/IconButton";
import { Input } from "@/shared/components/ui/Input";
import { completeHttpUrl } from "@/shared/model/completeHttpUrl";
import { validateSourceUrl } from "../model/sourceDraftChanges";
import type { SourceChange } from "../types/analysis";

export type SourceDraftAddFormProps = {
  sources: ProjectSource[];
  input: string;
  setInput: (url: string) => void;
  disabled: boolean;
  pending: boolean;
  onChange: (change: SourceChange, afterSave: () => void) => void;
};

export function SourceDraftAddForm({
  sources,
  input,
  setInput,
  disabled,
  pending,
  onChange,
  afterSave,
  cancelEntry,
  inputRef,
}: SourceDraftAddFormProps & {
  afterSave: () => void;
  cancelEntry: () => void;
  inputRef?: Ref<HTMLInputElement>;
}) {
  const fieldId = useId();
  const [error, setError] = useState("");

  return (
    <form
      className="grid gap-2"
      noValidate
      onSubmit={(event) => {
        event.preventDefault();
        if (disabled || pending) return;
        const result = validateSourceUrl(input, sources);
        if (!result.value) {
          setError(result.error ?? "");
          return;
        }
        setInput(result.value);
        onChange({ kind: "add", url: result.value }, afterSave);
      }}
    >
      <FormField
        id={fieldId}
        label="Public list page URL"
        labelClassName="text-label-xs"
        feedback={
          error ? { message: { kind: "field-error", text: error } } : undefined
        }
      >
        {(field) => (
          <div className="grid gap-2 sm:grid-cols-[minmax(0,var(--container-project-create))_auto] sm:justify-start">
            <div className="flex w-full min-w-0 gap-2">
              <Input
                {...field}
                type="url"
                ref={inputRef}
                placeholder="https://example.com/notices"
                className="min-w-0 flex-1"
                value={input}
                onChange={(event) => {
                  setInput(event.target.value);
                  setError("");
                }}
                onBlur={(event) => {
                  const completed = completeHttpUrl(event.currentTarget.value);
                  if (completed !== input) setInput(completed);
                }}
                disabled={disabled || pending}
              />
              <IconButton
                icon="close"
                label="Cancel adding source"
                type="button"
                className="w-(--size-control-lg) shrink-0 text-muted-foreground"
                disabled={pending}
                onClick={() => {
                  setError("");
                  cancelEntry();
                }}
              />
            </div>
            <Button
              type="submit"
              className="justify-self-start"
              disabled={disabled || pending || !input.trim()}
            >
              {pending ? "Adding…" : "Add to draft"}
            </Button>
          </div>
        )}
      </FormField>
    </form>
  );
}
