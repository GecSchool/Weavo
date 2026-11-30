import { LandingActions } from "@/features/projects/components/LandingActions";
import { Logo } from "@/shared/components/ui/Logo";

export default function Home() {
  return (
    <div className="min-h-dvh bg-background font-ui text-foreground">
      <header className="flex min-h-workspace-header items-center border-0 border-b border-solid border-border px-6 sm:px-workspace-inset">
        <Logo />
      </header>
      <main className="mx-auto grid w-full max-w-project-list gap-8 px-6 py-workspace-inset text-center">
        <section className="mx-auto grid w-full max-w-project-create gap-6">
          <h1 className="m-0 text-4xl font-semibold tracking-tight sm:text-5xl">
            Turn public web pages into structured data
          </h1>
          <p className="m-0 text-body-sm leading-body-sm text-muted-foreground">
            Describe what you want to collect, review suggested fields, and use
            your results in Weavo or through its API.
          </p>
          <div className="justify-self-center">
            <LandingActions />
          </div>
        </section>
        <section
          aria-label="How Weavo works"
          className="grid gap-6 border-0 border-t border-solid border-border py-8 text-left sm:grid-cols-3"
        >
          <div className="grid gap-2">
            <h2 className="m-0 text-title-base font-semibold">
              Add public pages
            </h2>
            <p className="m-0 text-body-sm leading-body-sm text-muted-foreground">
              Start with the public list pages that contain the data you need.
            </p>
          </div>
          <div className="grid gap-2">
            <h2 className="m-0 text-title-base font-semibold">
              Review the analysis
            </h2>
            <p className="m-0 text-body-sm leading-body-sm text-muted-foreground">
              Check fields and samples before you approve collection.
            </p>
          </div>
          <div className="grid gap-2">
            <h2 className="m-0 text-title-base font-semibold">Use your data</h2>
            <p className="m-0 text-body-sm leading-body-sm text-muted-foreground">
              Browse collected records or integrate the project API.
            </p>
          </div>
        </section>
        <p className="m-0 text-body-xs text-muted-foreground">
          Weavo supports public text pages. Sites requiring login or CAPTCHA,
          images, and attachments are outside that scope.
        </p>
      </main>
    </div>
  );
}
