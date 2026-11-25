import Link from "next/link";
import { Button, buttonClasses } from "@/shared/components/ui/Button";
import { IconButton } from "@/shared/components/ui/IconButton";
import { FormField } from "@/shared/components/ui/FormField";
import { Icon } from "@/shared/components/ui/Icon";
import { Input } from "@/shared/components/ui/Input";
import { Textarea } from "@/shared/components/ui/Textarea";
import { useProjectCreation } from "../model/useProjectCreation";
import { ProjectEmailPreference } from "./ProjectEmailPreference";

const note = "m-0 text-body-xs leading-body-xs text-muted-foreground";

export function CreateProjectForm({
  form,
}: {
  form: ReturnType<typeof useProjectCreation>;
}) {
  if (form.attempt) {
    const created = !!form.attempt.projectId;
    return (
      <section className="grid justify-items-start gap-4">
        <h1 className="m-0 text-auth-heading">
          {form.pending
            ? created
              ? "Starting analysis…"
              : "Creating project…"
            : created
              ? "Project created"
              : form.expired
                ? "Check your project list"
                : "Confirm the existing request"}
        </h1>
        <p className="m-0 text-body-sm">{form.attempt.input.name}</p>
        <p className="m-0 text-body-sm text-muted-foreground">
          {form.message ||
            (created
              ? "You can start analysis again without creating another project."
              : form.expired
                ? "The request is past the safe retry window. Check your project list before starting again."
                : "Retry uses the original project details and the same request key.")}
        </p>
        <div className="flex flex-wrap items-center gap-3">
          {!form.expired && (
            <Button onClick={form.retry} disabled={form.pending}>
              {created ? "Start analysis again" : "Retry creation"}
            </Button>
          )}
          <Link
            href="/projects"
            className={buttonClasses({
              variant: "outline",
              className: "no-underline",
            })}
          >
            Go to projects
          </Link>
          {form.expired && (
            <Button variant="link" onClick={form.discardExpired}>
              Start a new request
            </Button>
          )}
        </div>
      </section>
    );
  }

  return (
    <form
      className="grid gap-6"
      noValidate
      aria-busy={form.pending}
      onSubmit={form.submit}
    >
      <FormField
        id="project-name"
        label="Project name"
        error={form.errors.name}
      >
        {(field) => (
          <Input
            {...field}
            required
            value={form.input.name}
            placeholder="e.g. Public grants monitor"
            onChange={(event) =>
              form.setInput({ ...form.input, name: event.target.value })
            }
          />
        )}
      </FormField>
      <FormField
        id="project-purpose"
        label="Collection purpose"
        error={form.errors.purpose}
        hint="Used to recommend fields. The purpose cannot be changed after creation."
      >
        {(field) => (
          <Textarea
            {...field}
            required
            className="min-h-project-purpose resize-none"
            value={form.input.purpose}
            placeholder="Describe the data you want to collect"
            onChange={(event) =>
              form.setInput({ ...form.input, purpose: event.target.value })
            }
          />
        )}
      </FormField>
      <fieldset className="m-0 grid min-w-0 content-start gap-2 border-0 p-0 lg:min-h-project-source-area">
        <legend className="mb-2 p-0 text-body-sm font-medium">
          Public list page URLs
        </legend>
        {form.input.sourceUrls.map((url, index) => (
          <div
            className="grid grid-cols-[minmax(0,1fr)_auto] items-start gap-2"
            key={index}
          >
            <FormField
              id={`source-url-${index}`}
              label={<span className="sr-only">Public URL {index + 1}</span>}
              error={form.errors.sourceUrls[index]}
            >
              {(field) => (
                <Input
                  {...field}
                  type="url"
                  required
                  value={url}
                  placeholder="https://example.com/notices"
                  onChange={(event) =>
                    form.setInput({
                      ...form.input,
                      sourceUrls: form.input.sourceUrls.map((item, position) =>
                        position === index ? event.target.value : item,
                      ),
                    })
                  }
                />
              )}
            </FormField>
            {form.input.sourceUrls.length > 1 ? (
              <IconButton
                icon="close"
                iconSize="sm"
                label={`Remove URL ${index + 1}`}
                onClick={() =>
                  form.setInput({
                    ...form.input,
                    sourceUrls: form.input.sourceUrls.filter(
                      (_, position) => position !== index,
                    ),
                  })
                }
              />
            ) : (
              <span
                aria-hidden="true"
                className="[width:var(--size-control-default)]"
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
          onClick={() =>
            form.setInput({
              ...form.input,
              sourceUrls: [...form.input.sourceUrls, ""],
            })
          }
        >
          <Icon name="add" size="sm" /> Add another URL
        </Button>
      </fieldset>
      <ProjectEmailPreference
        layout="block"
        className="lg:min-h-project-notice-area"
        checked={form.input.emailEnabled}
        onChange={(emailEnabled) =>
          form.setInput({ ...form.input, emailEnabled })
        }
      />
      {form.message && (
        <p role="alert" className="m-0 text-body-sm text-destructive">
          {form.message}
        </p>
      )}
      <Button
        type="submit"
        className="justify-self-start"
        disabled={form.pending}
      >
        Create project &amp; start analysis
      </Button>
    </form>
  );
}
