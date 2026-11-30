import { Button } from "@/shared/components/ui/Button";
import { FormField } from "@/shared/components/ui/FormField";
import {
  FormFieldFeedback,
  type FormFeedback,
} from "@/shared/components/ui/FormFieldFeedback";
import { Icon } from "@/shared/components/ui/Icon";
import { IconButton } from "@/shared/components/ui/IconButton";
import { Input } from "@/shared/components/ui/Input";
import { Textarea } from "@/shared/components/ui/Textarea";
import { completeHttpUrl } from "@/shared/model/completeHttpUrl";
import type { ProjectCreationErrors } from "../model/useProjectCreation";
import type { NewProject } from "../types/projectApi";
import { ProjectEmailPreference } from "./ProjectEmailPreference";

const note = "m-0 text-body-xs leading-body-xs text-muted-foreground";

function fieldFeedback(text?: string): FormFeedback {
  return text ? { message: { kind: "field-error", text } } : {};
}

export function CreateProjectFields({
  input,
  errors,
  disabled,
  message,
  onChange,
}: {
  input: NewProject;
  errors?: ProjectCreationErrors;
  disabled?: boolean;
  message?: string;
  onChange?: (input: NewProject) => void;
}) {
  function changeUrl(index: number, value: string) {
    onChange?.({
      ...input,
      sourceUrls: input.sourceUrls.map((url, position) =>
        position === index ? value : url,
      ),
    });
  }

  return (
    <>
      <FormField
        id="project-name"
        label="Project name"
        feedback={fieldFeedback(errors?.name)}
      >
        {(field) => (
          <Input
            {...field}
            required
            disabled={disabled}
            value={input.name}
            placeholder="e.g. Public grants monitor"
            onChange={(event) =>
              onChange?.({ ...input, name: event.target.value })
            }
          />
        )}
      </FormField>
      <FormField
        id="project-purpose"
        label="Collection purpose"
        feedback={fieldFeedback(errors?.purpose)}
        hint="Used to recommend fields. The purpose cannot be changed after creation."
      >
        {(field) => (
          <Textarea
            {...field}
            required
            disabled={disabled}
            className="min-h-project-purpose resize-none"
            value={input.purpose}
            placeholder="Describe the data you want to collect"
            onChange={(event) =>
              onChange?.({ ...input, purpose: event.target.value })
            }
          />
        )}
      </FormField>
      <fieldset className="m-0 grid min-w-0 content-start gap-2 border-0 p-0 lg:min-h-project-source-area">
        <legend className="mb-2 p-0 text-body-sm font-medium">
          Public list page URLs
        </legend>
        {input.sourceUrls.map((url, index) => (
          <div
            className={
              input.sourceUrls.length > 1
                ? "grid grid-cols-[minmax(0,1fr)_auto] items-start gap-2"
                : "min-w-0"
            }
            key={index}
          >
            <FormField
              id={`source-url-${index}`}
              label={`Public URL ${index + 1}`}
              labelClassName="sr-only"
              feedback={{
                ...fieldFeedback(errors?.sourceUrls[index]),
                reserveSpace: false,
              }}
            >
              {(field) => (
                <Input
                  {...field}
                  type="url"
                  required
                  disabled={disabled}
                  value={url}
                  placeholder="https://example.com/notices"
                  onChange={(event) =>
                    changeUrl(index, event.currentTarget.value)
                  }
                  onBlur={(event) => {
                    const value = event.currentTarget.value;
                    const completed = completeHttpUrl(value);
                    if (completed !== value) changeUrl(index, completed);
                  }}
                />
              )}
            </FormField>
            {input.sourceUrls.length > 1 && (
              <IconButton
                icon="close"
                iconSize="sm"
                label={`Remove URL ${index + 1}`}
                disabled={disabled}
                onClick={() =>
                  onChange?.({
                    ...input,
                    sourceUrls: input.sourceUrls.filter(
                      (_, position) => position !== index,
                    ),
                  })
                }
              />
            )}
          </div>
        ))}
        <p className={note}>
          Enter the public page that lists the items you want to collect.
        </p>
        <p className={note}>
          Pages requiring login or CAPTCHA, images and attachments are
          unsupported.
        </p>
        <Button
          variant="ghost"
          size="sm"
          className="justify-self-start"
          disabled={disabled}
          onClick={() =>
            onChange?.({
              ...input,
              sourceUrls: [...input.sourceUrls, ""],
            })
          }
        >
          <Icon name="add" size="sm" /> Add another URL
        </Button>
      </fieldset>
      <div className="grid content-start lg:min-h-project-notice-area">
        <ProjectEmailPreference
          layout="block"
          checked={input.emailEnabled}
          disabled={disabled}
          onChange={(emailEnabled) => onChange?.({ ...input, emailEnabled })}
        />
        <FormFieldFeedback
          lines={2}
          message={message ? { kind: "form-error", text: message } : undefined}
        />
      </div>
      <Button type="submit" className="justify-self-start" disabled={disabled}>
        Create project &amp; start analysis
      </Button>
    </>
  );
}
