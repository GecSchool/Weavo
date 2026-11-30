import { failure, response } from "../http.mjs";

export const demoEmail = "alex@example.test";
export const demoPassword = "Weavo-demo1!";
const refreshCookie = "weavo_refresh";
const cookieOptions = "Path=/; HttpOnly; Secure; SameSite=Lax";
const accessTokenLifetime = 5 * 60_000;

function session({ state, headers }) {
  const value = headers.cookie
    ?.split(/; */)
    .find((item) => item.startsWith(refreshCookie + "="));
  return value
    ? state.sessions.get(value.slice(refreshCookie.length + 1))
    : undefined;
}

export function clearSession(state, current) {
  if (!current) return;
  state.sessions.delete(current.refresh);
  state.access.delete(current.access);
}

export const expiredCookie = {
  "Set-Cookie": `${refreshCookie}=; ${cookieOptions}; Max-Age=0`,
};

export function seed(state) {
  const owner = {
    user_id: "45e6792b-3677-4a65-a3d1-783af0cb0971",
    email: demoEmail,
    name: "Alex Morgan",
  };
  state.accounts = new Map([[demoEmail, { owner, password: demoPassword }]]);
  state.sessions = new Map();
  state.access = new Map();
  state.authorize = (authorization) => {
    const token = authorization?.replace(/^Bearer /, "");
    const current = state.access.get(token);
    if (!current) return undefined;
    if (Date.now() >= current.accessExpiresAt) {
      state.access.delete(token);
      return undefined;
    }
    return state.accounts.get(current.email)?.owner;
  };
}

function signIn({ state, id }, email) {
  const next = {
    email,
    refresh: id(),
    access: id(),
    csrf: id(),
    accessExpiresAt: Date.now() + accessTokenLifetime,
  };
  state.sessions.set(next.refresh, next);
  state.access.set(next.access, next);
  return response(
    200,
    { access_token: next.access, csrf_token: next.csrf },
    {
      "Set-Cookie": `${refreshCookie}=${next.refresh}; ${cookieOptions}`,
    },
  );
}

export function register({ route }) {
  const publicRoute = { publicRoute: true };
  route(
    "POST",
    "/auth/v1/login",
    (ctx) => {
      const { email, password } = ctx.body;
      const account = ctx.state.accounts.get(email);
      return account?.password === password && account
        ? signIn(ctx, email)
        : failure(401, "INVALID_CREDENTIALS", "Invalid email or password.");
    },
    publicRoute,
  );

  route(
    "GET",
    "/auth/v1/csrf",
    (ctx) => {
      const current = session(ctx);
      return current
        ? response(200, { csrf_token: current.csrf })
        : failure(401, "UNAUTHENTICATED", "No refresh session.");
    },
    publicRoute,
  );

  route(
    "POST",
    "/auth/v1/refresh",
    (ctx) => {
      const current = session(ctx);
      if (
        !current ||
        ctx.headers["x-csrf-token"] !== current.csrf ||
        !ctx.state.accounts.has(current.email)
      ) {
        return failure(401, "UNAUTHENTICATED", "Invalid refresh session.");
      }
      // Rotation consumes the refresh session. Issued bearer tokens expire separately.
      ctx.state.sessions.delete(current.refresh);
      return signIn(ctx, current.email);
    },
    publicRoute,
  );

  route(
    "POST",
    "/auth/v1/logout",
    (ctx) => {
      const current = session(ctx);
      if (current && ctx.headers["x-csrf-token"] !== current.csrf)
        return failure(403, "INVALID_CSRF", "Invalid CSRF token.");
      clearSession(ctx.state, current);
      return response(204, undefined, expiredCookie);
    },
    publicRoute,
  );

  route("GET", "/auth/v1/me", (ctx) =>
    response(200, ctx.state.authorize(ctx.headers.authorization)),
  );
}
