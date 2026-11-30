import Link from "next/link";
import { Button, buttonClasses } from "@/shared/components/ui/Button";
import { workspaceHomeHref } from "@/shared/model/workspaceLinks";
import type { useProjectCreation } from "../model/useProjectCreation";
import { CreateProjectFields } from "./CreateProjectFields";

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
          {created
            ? "Project created"
            : form.expired
              ? "Check your projects"
              : "Confirm the existing request"}
        </h1>
        <p className="m-0 text-body-sm">{form.attempt.input.name}</p>
        <p className="m-0 text-body-sm text-muted-foreground">
          {form.message ||
            (created
              ? "You can start analysis again without creating another project."
              : form.expired
                ? "The request is past the safe retry window. Check your projects from the dashboard before starting again."
                : "Retry uses the original project details and the same request key.")}
        </p>
        <div className="flex flex-wrap items-center gap-3">
          {!form.expired && (
            <Button disabled={form.pending} onClick={form.retry}>
              {created ? "Start analysis again" : "Retry creation"}
            </Button>
          )}
          <Link
            href={workspaceHomeHref}
            className={buttonClasses({
              variant: "outline",
              className: "no-underline",
            })}
          >
            Open dashboard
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
      <CreateProjectFields
        input={form.input}
        errors={form.errors}
        message={form.message}
        disabled={form.pending}
        onChange={form.setInput}
      />
    </form>
  );
}
