import { createContext } from "react";

export const RuleIssueIds = createContext<ReadonlyMap<string, string>>(
  new Map(),
);
