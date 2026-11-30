import { failure, response } from "../http.mjs";
import { now } from "../timeline.mjs";
import { missingProject, ownedProject } from "./projects.mjs";

const root = "/api/projects/{p}/keys";

export function seed(state) {
  state.authorizeKey = ({ headers, params }) => {
    for (const key of state.keys.values()) {
      if (key.projectId === params.p && key.secret === headers["x-api-key"]) {
        key.last_used_at = now();
        return key;
      }
    }
  };
}

export function register({ route }) {
  route("GET", root, (ctx) => {
    if (!ownedProject(ctx)) return missingProject();
    const keys = [...ctx.state.keys.values()]
      .filter((key) => key.projectId === ctx.params.p)
      .map(({ key_id, name, last_used_at }) => ({
        key_id,
        name,
        last_used_at,
      }));
    return response(200, { keys });
  });
  route("POST", root, (ctx) => {
    if (!ownedProject(ctx)) return missingProject();
    if (typeof ctx.body.name !== "string" || !ctx.body.name.trim())
      return failure(422, "INVALID_NAME", "Enter an API key name.");
    const key = {
      key_id: ctx.id(),
      secret: "weavo_mock_" + ctx.id(),
      name: ctx.body.name.trim(),
      projectId: ctx.params.p,
      last_used_at: null,
    };
    ctx.state.keys.set(key.key_id, key);
    return response(201, { key_id: key.key_id, secret: key.secret });
  });
  route("DELETE", root + "/{k}", (ctx) => {
    if (!ownedProject(ctx)) return missingProject();
    const key = ctx.state.keys.get(ctx.params.k);
    if (!key || key.projectId !== ctx.params.p)
      return failure(404, "KEY_NOT_FOUND", "The key does not exist.");
    ctx.state.keys.delete(ctx.params.k);
    return response(204);
  });
}
