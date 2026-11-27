"use client";

import { useMutation } from "@tanstack/react-query";
import { useState, type FormEvent } from "react";
import { ApiError } from "@/shared/types/ApiError";
import { useAuthRuntime } from "./AuthProvider";
import { readEmailAddress } from "./authValidation";

export function useSignIn() {
  const { session } = useAuthRuntime();
  const [email, setEmail] = useState("");
  const [password, setPassword] = useState("");
  const [emailError, setEmailError] = useState("");
  const [passwordError, setPasswordError] = useState("");
  const login = useMutation({ mutationFn: session.login, gcTime: 0 });
  const incorrect =
    login.error instanceof ApiError && login.error.status === 401;

  function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (login.isPending) {
      return;
    }
    const address = readEmailAddress(email);
    setEmailError(address ? "" : "Enter a valid email address.");
    setPasswordError(password ? "" : "Enter your password.");
    if (address && password) {
      login.mutate({ email: address, password });
    }
  }

  return {
    email,
    password,
    emailError,
    passwordError:
      passwordError || (incorrect ? "Email or password is incorrect." : ""),
    requestError:
      login.isError && !incorrect ? "We couldn’t sign you in. Try again." : "",
    pending: login.isPending,
    succeeded: login.isSuccess,
    changeEmail(value: string) {
      setEmail(value);
      setEmailError("");
      login.reset();
    },
    changePassword(value: string) {
      setPassword(value);
      setPasswordError("");
      login.reset();
    },
    submit,
  };
}
