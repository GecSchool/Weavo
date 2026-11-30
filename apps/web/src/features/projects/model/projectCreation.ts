import { ApiError } from "@/shared/types/ApiError";
import type {
  AvailableProject,
  NewProject,
  ProjectService,
} from "../types/projectApi";

export const emptyProjectInput: NewProject = {
  name: "",
  purpose: "",
  sourceUrls: [""],
  emailEnabled: false,
};

const minimumRetention = 24 * 60 * 60 * 1_000;

export type CreationAttempt = {
  key: string;
  startedAt: number;
  input: NewProject;
  projectId?: string;
};

function attemptKey(userId: string) {
  return `weavo.project-creation.${userId}`;
}

export function creationStorage() {
  try {
    return window.sessionStorage;
  } catch {
    return undefined;
  }
}

export function readCreationAttempt(
  storage: Storage | undefined,
  userId: string,
) {
  try {
    const raw = storage?.getItem(attemptKey(userId));
    if (!raw) return null;
    const value: CreationAttempt = JSON.parse(raw);
    if (
      typeof value.key !== "string" ||
      !Number.isFinite(value.startedAt) ||
      typeof value.input?.name !== "string" ||
      typeof value.input.purpose !== "string" ||
      typeof value.input.emailEnabled !== "boolean" ||
      !Array.isArray(value.input.sourceUrls) ||
      !value.input.sourceUrls.every((url) => typeof url === "string") ||
      (value.projectId !== undefined && typeof value.projectId !== "string")
    )
      return null;
    return value;
  } catch {
    return null;
  }
}

export function writeCreationAttempt(
  storage: Storage | undefined,
  userId: string,
  attempt: CreationAttempt | null,
) {
  try {
    if (attempt) storage?.setItem(attemptKey(userId), JSON.stringify(attempt));
    else storage?.removeItem(attemptKey(userId));
  } catch {
    // The current page still retains the original input and key.
  }
}

export function isCreationRetryExpired(
  attempt: CreationAttempt,
  now = Date.now(),
) {
  return !attempt.projectId && now - attempt.startedAt >= minimumRetention;
}

export function isConfirmedCreationFailure(error: unknown) {
  return (
    error instanceof ApiError &&
    error.kind === "http" &&
    (error.status === 400 || error.status === 422)
  );
}

export function canStartInitialAnalysis(project: AvailableProject) {
  return (
    !project.currentAnalysisId &&
    !project.currentJobId &&
    ["DRAFT", "CREATED", "NOT_STARTED", "ANALYSIS_NOT_STARTED"].includes(
      project.status,
    )
  );
}

export async function startInitialAnalysis(
  service: Pick<ProjectService, "get" | "listSources" | "beginAnalysis">,
  projectId: string,
) {
  const current = await service.get(projectId);
  if (current.currentAnalysisId) return current.currentAnalysisId;

  const sources = await service.listSources(projectId);
  if (!sources.length) {
    throw new ApiError({
      kind: "http",
      code: "PROJECT_HAS_NO_SOURCES",
      message: "The project has no sources to analyze.",
      retryable: false,
    });
  }
  try {
    const result = await service.beginAnalysis(
      projectId,
      sources.map(({ id }) => id),
      "initial",
    );
    return result.analysisId;
  } catch (error) {
    if (error instanceof ApiError && error.code === "ANALYSIS_IN_PROGRESS") {
      const { currentAnalysisId } = await service.get(projectId);
      if (currentAnalysisId) return currentAnalysisId;
    }
    throw error;
  }
}
