"use client";

import { useEffect, useId, useRef, useState } from "react";
import { DraftAddButton } from "./DraftAddButton";
import {
  SourceDraftAddForm,
  type SourceDraftAddFormProps,
} from "./SourceDraftAddForm";

const disclosure =
  "grid motion-safe:transition-[grid-template-rows] motion-safe:duration-(--duration-ui-fast) motion-safe:ease-out";

export function DraftSourceAddition(props: SourceDraftAddFormProps) {
  const [open, setOpen] = useState(false);
  const formId = useId();
  const trigger = useRef<HTMLButtonElement>(null);
  const input = useRef<HTMLInputElement>(null);
  const returnFocus = useRef(false);
  useEffect(() => {
    if (open) {
      input.current?.focus({ preventScroll: true });
    } else if (returnFocus.current) {
      trigger.current?.focus({ preventScroll: true });
      returnFocus.current = false;
    }
  }, [open]);

  return (
    <div className="min-w-0">
      <div
        inert={open}
        aria-hidden={open || undefined}
        className={`${disclosure} ${open ? "grid-rows-[0fr]" : "grid-rows-[1fr]"}`}
      >
        <div className="min-h-0 overflow-clip">
          <DraftAddButton
            ref={trigger}
            aria-expanded={open}
            aria-controls={formId}
            disabled={props.disabled}
            onClick={() => setOpen(true)}
          >
            Add source
          </DraftAddButton>
        </div>
      </div>
      <div
        id={formId}
        inert={!open}
        aria-hidden={!open || undefined}
        className={`${disclosure} ${open ? "grid-rows-[1fr]" : "grid-rows-[0fr]"}`}
      >
        <div className="min-h-0 overflow-clip [overflow-clip-margin:var(--spacing-1)]">
          <div
            className={`motion-safe:transition-[opacity,translate] motion-safe:duration-(--duration-ui-fast) motion-safe:ease-out ${open ? "opacity-100 translate-y-0" : "opacity-0 -translate-y-1"}`}
          >
            <SourceDraftAddForm
              {...props}
              inputRef={input}
              disabled={props.disabled || !open}
              afterSave={() => props.setInput("")}
              cancelEntry={() => {
                props.setInput("");
                returnFocus.current = true;
                setOpen(false);
              }}
            />
          </div>
        </div>
      </div>
    </div>
  );
}
