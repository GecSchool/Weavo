import type { InternalAxiosRequestConfig } from "axios";
import { describe, expect, it, vi } from "vitest";
import { createApiClient } from "@/shared/services/apiClients";
import { createProjectService } from "./projectService";

const project = {
  project_id: "p1",
  name: "Public grants",
  purpose: "Watch announcements",
  email_enabled: false,
  status: "READY",
  current_analysis_id: "a1",
  current_job_id: null,
};

describe("project request contracts", () => {
  it("keeps blocked projects distinct and preserves an active analysis reference", async () => {
    const projectService = createProjectService(
      createApiClient({
        adapter: async (config) => ({
          config,
          status: 200,
          statusText: "OK",
          headers: {},
          data: {
            projects: [
              project,
              { project_id: "p2", name: "Former project", status: "DELETING" },
            ],
          },
        }),
      }),
    );
    await expect(projectService.list()).resolves.toEqual([
      {
        kind: "available",
        id: "p1",
        name: "Public grants",
        status: "READY",
        purpose: "Watch announcements",
        emailEnabled: false,
        currentAnalysisId: "a1",
        currentJobId: null,
        lastSuccessAt: null,
      },
      { kind: "blocked", id: "p2", name: "Former project", status: "DELETING" },
    ]);
  });

  it("sends the project's exact request key and starts analysis with source IDs", async () => {
    const adapter = vi.fn(async (config: InternalAxiosRequestConfig) => ({
      config,
      headers: {},
      status: config.url?.endsWith("analyses") ? 202 : 201,
      statusText: "Accepted",
      data: { project_id: "p1", analysis_id: "a1", job_id: "j1" },
    }));
    const service = createProjectService(createApiClient({ adapter }));
    const input = {
      name: "Public grants",
      purpose: "Watch announcements",
      sourceUrls: ["https://example.test/news?sort=latest"],
      emailEnabled: true,
    };
    await expect(service.create(input, "key-1")).resolves.toEqual({
      projectId: "p1",
    });
    await expect(
      service.beginAnalysis("p1", ["s1", "s2"], "initial"),
    ).resolves.toEqual({ analysisId: "a1", jobId: "j1" });
    const [create, launch] = adapter.mock.calls.map(([request]) => request);
    expect(create.headers.get("Idempotency-Key")).toBe("key-1");
    expect(JSON.parse(String(create.data))).toEqual({
      name: input.name,
      purpose: input.purpose,
      source_urls: input.sourceUrls,
      email_enabled: true,
    });
    expect(launch.url).toBe("/control/v1/projects/p1/analyses");
    expect(JSON.parse(String(launch.data))).toEqual({
      project_source_ids: ["s1", "s2"],
      mode: "initial",
    });
  });
});
