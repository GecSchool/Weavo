import Link from "next/link";
import { Button } from "@/shared/components/ui/Button";
import { classes } from "@/shared/components/ui/classNames";
import { FormField } from "@/shared/components/ui/FormField";
import { Input } from "@/shared/components/ui/Input";
import type { useSignInFlow } from "../model/useSignInFlow";

const errorAnimation = "motion-safe:animate-fade-in";

export function SignInForm({
  form,
}: {
  form: ReturnType<typeof useSignInFlow>;
}) {
  const { signIn, state, retrySession, submitDisabled } = form;
  const submitting = signIn.pending || state === "signedIn";
  return (
    <form
      className="grid"
      noValidate
      onSubmit={signIn.submit}
      aria-busy={submitting}
    >
      {state === "sessionLost" && (
        <p className="m-0 mb-6 text-body-sm" role="status">
          Your session ended. Sign in again.
        </p>
      )}
      {state === "unavailable" && (
        <div className="mb-6 grid gap-2">
          <p className="m-0 text-body-sm" role="alert">
            We couldn’t restore your session.
          </p>
          <Button
            className="justify-self-start"
            variant="outline"
            onClick={retrySession}
          >
            Retry session check
          </Button>
        </div>
      )}
      <FormField
        id="sign-in-email"
        label="Email address"
        reserveErrorSpace
        error={
          signIn.emailError && (
            <span role="alert" className={errorAnimation}>
              {signIn.emailError}
            </span>
          )
        }
      >
        {(field) => (
          <Input
            {...field}
            required
            type="email"
            autoComplete="username"
            placeholder="you@example.com"
            value={signIn.email}
            readOnly={submitting}
            onChange={(event) => signIn.changeEmail(event.target.value)}
          />
        )}
      </FormField>
      <FormField
        id="sign-in-password"
        label="Password"
        labelAction={
          <Link
            className="-my-0.5 ml-auto rounded-sm py-0.5 text-label-sm text-foreground underline underline-offset-4 hover:decoration-2 focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-foreground"
            href="/reset-password"
          >
            Forgot password?
          </Link>
        }
        reserveErrorSpace={!signIn.requestError}
        error={
          signIn.passwordError && (
            <span role="alert" className={errorAnimation}>
              {signIn.passwordError}
            </span>
          )
        }
      >
        {(field) => (
          <Input
            {...field}
            required
            type="password"
            autoComplete="current-password"
            placeholder="Enter your password"
            value={signIn.password}
            readOnly={submitting}
            onChange={(event) => signIn.changePassword(event.target.value)}
          />
        )}
      </FormField>
      {signIn.requestError && (
        <p
          role="alert"
          className={classes(
            "m-0 box-border min-h-6 py-0.5 text-body-sm wrap-anywhere text-destructive",
            errorAnimation,
          )}
        >
          {signIn.requestError}
        </p>
      )}
      <Button
        type="submit"
        disabled={submitDisabled}
        className={classes("mt-3", submitting && "disabled:[opacity:1]")}
      >
        {submitting ? "Signing in…" : "Sign in"}
      </Button>
    </form>
  );
}
