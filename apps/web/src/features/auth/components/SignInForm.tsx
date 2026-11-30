import Link from "next/link";
import { Button } from "@/shared/components/ui/Button";
import { classes } from "@/shared/components/ui/classNames";
import { FormField } from "@/shared/components/ui/FormField";
import { Input } from "@/shared/components/ui/Input";
import type { useSignInFlow } from "../model/useSignInFlow";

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
        feedback={{
          message: signIn.emailError
            ? { kind: "field-error", text: signIn.emailError }
            : undefined,
        }}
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
            className="-my-0.5 ml-auto rounded-sm py-0.5 text-label-sm text-foreground underline underline-offset-4 hover:decoration-2 focus-visible:[outline:var(--border-width-emphasis)_solid_var(--ui-foreground)] focus-visible:outline-offset-2"
            href="/reset-password"
          >
            Forgot password?
          </Link>
        }
        feedback={{
          message: signIn.passwordError
            ? { kind: "field-error", text: signIn.passwordError }
            : signIn.requestError
              ? { kind: "form-error", text: signIn.requestError }
              : undefined,
        }}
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
      <Button
        type="submit"
        disabled={submitDisabled}
        className={classes(
          "mt-auth-submit",
          submitting && "disabled:[opacity:1]",
        )}
      >
        {submitting ? "Signing in…" : "Sign in"}
      </Button>
    </form>
  );
}
