"use client";

import { createContext, useContext } from "react";

export function createServiceContext<T>(name: string) {
  const Context = createContext<T | null>(null);
  Context.displayName = name;
  function useService() {
    const value = useContext(Context);
    if (value === null) throw new Error(`${name} provider is required.`);
    return value;
  }
  return { Provider: Context.Provider, useService };
}
