import { failure, response } from "../http.mjs";
import { clearSession, expiredCookie } from "./auth-session.mjs";

function revokeAll(state, email) {
  for (const current of state.sessions.values()) {
    if (current.email === email) clearSession(state, current);
  }
}

function passwordIsValid(password) {
  return (
    typeof password === "string" &&
    password.length >= 10 &&
    /[a-z]/i.test(password) &&
    /\d/.test(password) &&
    /[^a-z0-9\s]/i.test(password)
  );
}

const publicRoute = { publicRoute: true };
export function seed(state) {
  state.verifications = new Map();
}

export function register({ route }) {
  for (const [purpose, path, proofField] of [
    ["signup", "/auth/v1/email-verifications", "verification_token"],
    ["reset", "/auth/v1/password-reset-requests", "reset_token"],
  ]) {
    route(
      "POST",
      path,
      ({ state, body }) => {
        if (purpose === "signup" || state.accounts.has(body.email)) {
          state.verifications.set(purpose + ":" + body.email, {
            validUntil: Date.now() + 300_000,
            tries: 0,
          });
        }
        return response(202);
      },
      publicRoute,
    );
    route(
      "POST",
      path + "/confirm",
      ({ body, state, scenarios, id }) => {
        const verification = state.verifications.get(
          purpose + ":" + body.email,
        );
        if (
          !verification ||
          scenarios.expiredCode ||
          verification.validUntil <= Date.now() ||
          verification.tries >= 5 ||
          verification.proof
        ) {
          return failure(
            400,
            "INVALID_CODE",
            "The code is invalid or expired.",
          );
        }
        verification.tries++;
        if (body.code !== "001234")
          return failure(
            400,
            "INVALID_CODE",
            "The code is invalid or expired.",
          );
        verification.proof = id();
        verification.proofUntil = Date.now() + 600_000;
        return response(200, { [proofField]: verification.proof });
      },
      publicRoute,
    );
  }

  function changePassword(purpose, ctx, password, proof) {
    const { state, body, scenarios, id } = ctx;
    const key = purpose + ":" + body.email;
    const entry = state.verifications.get(key);
    if (!passwordIsValid(password))
      return failure(422, "INVALID_PASSWORD", "Use a stronger password.");
    if (
      !entry?.proof ||
      entry.proof !== proof ||
      entry.proofUntil <= Date.now() ||
      scenarios.expiredProof
    ) {
      return failure(400, "INVALID_PROOF", "Verify this email again.");
    }
    state.verifications.delete(key);
    if (purpose === "signup") {
      if (state.accounts.has(body.email))
        return failure(409, "EMAIL_EXISTS", "This account already exists.");
      const owner = {
        user_id: id(),
        email: body.email,
        name: body.email.split("@")[0],
      };
      state.accounts.set(body.email, { owner, password });
      return response(201, { user_id: owner.user_id });
    }
    state.accounts.get(body.email).password = password;
    revokeAll(state, body.email);
    return response(204, undefined, expiredCookie);
  }

  route(
    "POST",
    "/auth/v1/signup",
    (ctx) =>
      changePassword(
        "signup",
        ctx,
        ctx.body.password,
        ctx.body.verification_token,
      ),
    publicRoute,
  );
  route(
    "POST",
    "/auth/v1/password-resets",
    (ctx) =>
      changePassword("reset", ctx, ctx.body.new_password, ctx.body.reset_token),
    publicRoute,
  );
  route("PATCH", "/auth/v1/me", ({ state, headers, body }) => {
    const owner = state.authorize(headers.authorization);
    if (!body.name?.trim())
      return failure(422, "INVALID_NAME", "Enter a name.");
    owner.name = body.name.trim();
    return response(200, owner);
  });
  route("DELETE", "/auth/v1/me", ({ state, headers, id }) => {
    const owner = state.authorize(headers.authorization);
    revokeAll(state, owner.email);
    state.accounts.delete(owner.email);
    for (const project of state.projects.values()) {
      if (project.owner === owner.user_id)
        state.projects.delete(project.project_id);
    }
    return response(202, { status: "ACCEPTED", job_id: id() }, expiredCookie);
  });
}
