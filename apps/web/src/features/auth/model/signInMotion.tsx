"use client";

import {
  createContext,
  useContext,
  useEffect,
  useMemo,
  useState,
  type ReactNode,
} from "react";
import { usePathname } from "next/navigation";
import { useStore } from "zustand";
import { createStore } from "zustand/vanilla";
import { workspaceHomeHref } from "@/shared/model/workspaceLinks";

type SignInMotion = {
  active: boolean;
  setDestination: (pathname: string | null) => void;
  retargetDestination: (pathname: string) => void;
};

const SignInMotionContext = createContext<SignInMotion | null>(null);

export function SignInMotionProvider({ children }: { children: ReactNode }) {
  const [motion] = useState(() => createStore<string | null>(() => null));
  const destination = useStore(motion);
  const pathname = usePathname();
  const active =
    destination !== null &&
    destination !== workspaceHomeHref &&
    destination === pathname;

  useEffect(() => {
    if (
      pathname &&
      pathname !== "/login" &&
      pathname !== workspaceHomeHref &&
      pathname !== motion.getState()
    ) {
      motion.setState(null);
    }
  }, [motion, pathname]);

  const value = useMemo(
    () => ({
      active,
      setDestination: motion.setState,
      retargetDestination(pathname: string) {
        motion.setState((current) =>
          current === workspaceHomeHref ? pathname : current,
        );
      },
    }),
    [active, motion],
  );
  return (
    <SignInMotionContext.Provider value={value}>
      {children}
    </SignInMotionContext.Provider>
  );
}

export function useSignInMotion() {
  return useContext(SignInMotionContext);
}
