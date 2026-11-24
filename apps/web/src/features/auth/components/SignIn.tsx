"use client";

import type { ComponentProps } from "react";
import { useSignInFlow } from "../model/useSignInFlow";
import { AuthShell } from "./AuthShell";
import { SignInForm } from "./SignInForm";

type SignInProps = Pick<
  ComponentProps<typeof AuthShell>,
  "title" | "description" | "footer"
> & { next: string };

export function SignIn({ next, ...shell }: SignInProps) {
  const form = useSignInFlow(next);
  return (
    <AuthShell
      {...shell}
      variant={form.signIn.incorrect ? "invalid" : "default"}
    >
      <SignInForm form={form} />
    </AuthShell>
  );
}
