import axios, {
  type AxiosInstance,
  type InternalAxiosRequestConfig,
} from "axios";
import { sessionChanged, type AuthSession } from "../model/session";
import type { SessionTicket } from "../types/session";

type SessionRequest = InternalAxiosRequestConfig & {
  weavoSession?: SessionTicket & { replayed?: boolean };
};

export function authorizeClient(
  client: AxiosInstance,
  getSession: () => AuthSession,
  protectedPath: (url: string | undefined) => boolean,
) {
  function currentTicket(config?: SessionRequest) {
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
    (config: SessionRequest) => {
      if (!protectedPath(config.url)) return config;

      const current = currentTicket(config);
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
      currentTicket(response.config);
      return response;
    },
    async (error: unknown) => {
      if (!axios.isAxiosError(error)) throw error;
      const config: SessionRequest | undefined = error.config;
      currentTicket(config);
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
      return client.request({
        ...config,
        weavoSession: { ...current, replayed: true },
      } as SessionRequest);
    },
  );
}
