import { CreateProject } from "@/features/projects/components/CreateProject";

export default function NewProjectPage() {
  return (
    <CreateProject>
      <div className="grid gap-2">
        <h1 className="m-0 text-auth-heading leading-auth-heading font-semibold">
          Create a project
        </h1>
        <p className="m-0 text-body-sm leading-body-sm text-muted-foreground">
          Define what you want to collect and add a public source.
        </p>
      </div>
    </CreateProject>
  );
}
