export type Credentials = { email: string; password: string };

export type SessionTokens = { accessToken: string; csrfToken: string };

export type SessionService = {
  login: (credentials: Credentials) => Promise<SessionTokens>;
  readCsrf: () => Promise<string>;
  refresh: (csrfToken: string) => Promise<SessionTokens>;
  logout: (csrfToken: string) => Promise<void>;
};

export type SessionState =
  "checking" | "signedIn" | "signedOut" | "sessionLost" | "unavailable";

export type SessionTicket = { generation: number; accessToken: string };

export type SessionAccess = {
  ticket: () => SessionTicket | undefined;
  renew: (previous: SessionTicket) => Promise<SessionTicket>;
  rejectAccess: (previous: SessionTicket) => void;
};
