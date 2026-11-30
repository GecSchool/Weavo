import { useQuery } from "@tanstack/react-query";
import { projectListOptions } from "./projectQueries";
import { useProjectService } from "./projectServices";

export function useProjectList(enabled = true) {
  return useQuery({ ...projectListOptions(useProjectService()), enabled });
}
