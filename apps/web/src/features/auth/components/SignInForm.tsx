import Link from "next/link";
import { Button } from "@/shared/components/ui/Button";
import { FormField } from "@/shared/components/ui/FormField";
import { Input } from "@/shared/components/ui/Input";
import type { useSignInFlow } from "../model/useSignInFlow";

export function SignInForm({
  form,
}: {
  form: ReturnType<typeof useSignInFlow>;
}) {
  const { signIn, state, retrySession, submitDisabled } = form;
  return (
    <form
      className={signIn.incorrect ? "grid gap-auth-invalid-gap" : "grid gap-6"}
      noValidate
      onSubmit={signIn.submit}
      aria-busy={signIn.pending}
    >
      {state === "sessionLost" && (
        <p className="m-0 text-body-sm" role="status">
          Your session ended. Sign in again.
        </p>
      )}
      {state === "unavailable" && (
        <div className="grid gap-2">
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
        error={
          signIn.emailError && <span role="alert">{signIn.emailError}</span>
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
            disabled={signIn.pending}
            onChange={(event) => signIn.changeEmail(event.target.value)}
          />
        )}
      </FormField>
      <FormField
        id="sign-in-password"
        label="Password"
        error={
          signIn.passwordError && (
            <span role="alert">{signIn.passwordError}</span>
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
            disabled={signIn.pending}
            onChange={(event) => signIn.changePassword(event.target.value)}
          />
        )}
      </FormField>
      <Link
        className={`w-fit text-body-sm leading-body-sm font-medium text-foreground no-underline hover:underline ${signIn.incorrect ? "-mt-7" : ""}`}
        href="/reset-password"
      >
        Forgot password?
      </Link>
      {signIn.requestError && (
        <p role="alert" className="m-0 text-body-sm text-destructive">
          {signIn.requestError}
        </p>
      )}
      <Button type="submit" disabled={submitDisabled}>
        {signIn.pending ? "Signing in…" : "Sign in"}
      </Button>
    </form>
  );
}
