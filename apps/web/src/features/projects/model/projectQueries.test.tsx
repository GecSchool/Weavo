import { QueryClientProvider } from "@tanstack/react-query";
import { renderHook, waitFor } from "@testing-library/react";
import type { ReactNode } from "react";
import { expect, it, vi } from "vitest";
import { createQueryClient } from "@/shared/model/createQueryClient";
import type { ProjectDetails, ProjectService } from "../types/projectApi";
import { projectDetailKey } from "./projectQueries";
import { ProjectServiceProvider } from "./projectServices";
import { useProjectDetails } from "./useProjectDetails";

it("loads and caches a project through the injected service contract", async () => {
  const detail: ProjectDetails = {
    id: "p",
    name: "Project",
    purpose: "Collect announcements",
    kind: "available",
    status: "ACTIVE",
    emailEnabled: true,
    currentAnalysisId: null,
    currentJobId: null,
    lastSuccessAt: null,
    sources: [],
  };
  const service: ProjectService = {
    list: vi.fn(),
    get: vi.fn().mockResolvedValue(detail),
    create: vi.fn(),
    listSources: vi.fn(),
    beginAnalysis: vi.fn(),
    update: vi.fn(),
    remove: vi.fn(),
  };
  const cache = createQueryClient();
  function Wrapper({ children }: { children: ReactNode }) {
    return (
      <QueryClientProvider client={cache}>
        <ProjectServiceProvider value={service}>
          {children}
        </ProjectServiceProvider>
      </QueryClientProvider>
    );
  }
  const { result } = renderHook(() => useProjectDetails("p"), {
    wrapper: Wrapper,
  });
  await waitFor(() => expect(result.current.data).toEqual(detail));
  expect(service.get).toHaveBeenCalledWith("p", expect.any(AbortSignal));
  expect(cache.getQueryData(projectDetailKey("p"))).toEqual(detail);
});
