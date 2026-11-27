import axios, {
  type AxiosInstance,
  type InternalAxiosRequestConfig,
} from "axios";
import { sessionChanged } from "../model/sessionFailure";
import type { SessionAccess, SessionTicket } from "../types/session";

type AuthenticatedRequest = InternalAxiosRequestConfig & {
  weavoSession?: SessionTicket & { replayed?: boolean };
};

export function authorizeClient(
  client: AxiosInstance,
  getSession: () => SessionAccess,
  protectedPath: (url: string | undefined) => boolean,
) {
  function readRequestSession(config?: AuthenticatedRequest) {
    const current = getSession().ticket();
    if (
      config?.weavoSession &&
      current?.generation !== config.weavoSession.generation
    ) {
      throw sessionChanged();
    }
    return current;
  }

  client.interceptors.request.use(
    (config: AuthenticatedRequest) => {
      if (!protectedPath(config.url)) return config;

      const current = readRequestSession(config);
      if (current) {
        config.headers.set("Authorization", `Bearer ${current.accessToken}`);
        config.weavoSession = {
          ...current,
          replayed: config.weavoSession?.replayed,
        };
      }
      return config;
    },
    undefined,
    { synchronous: true },
  );

  client.interceptors.response.use(
    (response) => {
      readRequestSession(response.config);
      return response;
    },
    async (error: unknown) => {
      if (!axios.isAxiosError(error)) throw error;
      const config: AuthenticatedRequest | undefined = error.config;
      readRequestSession(config);
      const previous = config?.weavoSession;
      if (
        error.response?.status !== 401 ||
        !config ||
        !previous ||
        config.signal?.aborted
      ) {
        throw error;
      }

      const session = getSession();
      if (previous.replayed) {
        session.rejectAccess(previous);
        throw error;
      }

      const current = await session.renew(previous);
      const retry: AuthenticatedRequest = {
        ...config,
        weavoSession: { ...current, replayed: true },
      };
      return client.request(retry);
    },
  );
}
