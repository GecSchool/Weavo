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

type SignInMotion = {
  active: boolean;
  setDestination: (pathname: string | null) => void;
};

const SignInMotionContext = createContext<SignInMotion | null>(null);

export function SignInMotionProvider({ children }: { children: ReactNode }) {
  const [motion] = useState(() => createStore<string | null>(() => null));
  const destination = useStore(motion);
  const pathname = usePathname();
  const active = destination !== null && destination === pathname;

  useEffect(() => {
    if (pathname && pathname !== "/login" && pathname !== motion.getState()) {
      motion.setState(null);
    }
  }, [motion, pathname]);

  const value = useMemo(
    () => ({ active, setDestination: motion.setState }),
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
