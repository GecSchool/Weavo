import { failure, response } from "./http.mjs";
import { createServer } from "node:http";
import { readFile, readdir } from "node:fs/promises";
import { randomUUID } from "node:crypto";
import { pathToFileURL } from "node:url";

const directory = new URL("./domains/", import.meta.url);
const contracts = new URL("../../../docs/contracts/openapi/", import.meta.url);
const id = randomUUID;
const methods = new Map();
for (const service of ["auth", "control", "data"]) {
  const doc = JSON.parse(
    await readFile(new URL(service + ".json", contracts), "utf8"),
  );
  for (const [path, operations] of Object.entries(doc.paths)) {
    for (const method of ["get", "post", "patch", "delete"]) {
      if (operations[method])
        methods.set(method.toUpperCase() + " " + path, operations[method]);
    }
  }
}

const routePattern = (path) =>
  new RegExp(
    "^" +
      path
        .replace(/[.*+?^$()|[\]\\]/g, "\\$&")
        .replace(/\{(\w+)\}/g, "(?<$1>[^/]+)") +
      "$",
  );
async function json(request) {
  let raw = "";
  for await (const chunk of request) {
    raw += chunk;
    if (raw.length > 1_000_000) throw new Error("Request too large");
  }
  return raw ? JSON.parse(raw) : {};
}

function redact(data) {
  if (data === undefined) return undefined;
  const keys = new Set([
    "password",
    "new_password",
    "code",
    "access_token",
    "csrf_token",
    "reset_token",
    "verification_token",
    "secret",
  ]);
  return JSON.parse(
    JSON.stringify(data, (key, value) =>
      keys.has(key) &&
      typeof value === "string" &&
      (key !== "code" || /^\d{6}$/.test(value))
        ? key === "code"
          ? "000000"
          : "Mock-redacted1!"
        : value,
    ),
  );
}

export async function createMockApi({ test = false } = {}) {
  const state = {};
  const faults = new Map();
  const trace = [];
  let scenarios = {};
  const routes = [];
  const modules = await readdir(directory).catch((error) => {
    if (error.code !== "ENOENT") throw error;
    return [];
  });
  const features = await Promise.all(
    modules
      .sort()
      .filter((name) => name.endsWith(".mjs"))
      .map((name) => import(new URL(name, directory))),
  );
  function reset() {
    for (const key of Object.keys(state)) delete state[key];
    Object.assign(state, {
      projects: new Map(),
      drafts: new Map(),
      jobs: new Map(),
      keys: new Map(),
    });
    faults.clear();
    trace.length = 0;
    scenarios = {};
    for (const feature of features) feature.seed?.(state);
    for (const feature of features) feature.afterSeed?.(state);
  }
  reset();

  function route(method, path, handle, { publicRoute = false } = {}) {
    const operation = method + " " + path;
    if (!methods.has(operation))
      throw new Error("Missing OpenAPI operation " + operation);
    if (routes.some((route) => route.operation === operation))
      throw new Error("Duplicate mock operation " + operation);
    routes.push({
      operation,
      method,
      pattern: routePattern(path),
      handle,
      publicRoute,
    });
  }
  for (const feature of features) feature.register({ route });
  routes.sort(
    (a, b) =>
      (a.pattern.source.match(/\(\?</g)?.length ?? 0) -
      (b.pattern.source.match(/\(\?</g)?.length ?? 0),
  );

  function send(res, result) {
    res.writeHead(result.status, {
      ...(result.data === undefined
        ? {}
        : { "Content-Type": "application/json" }),
      "Cache-Control": "no-store",
      ...result.headers,
    });
    res.end(
      result.data === undefined ? undefined : JSON.stringify(result.data),
    );
  }

  return createServer(async (req, res) => {
    const url = new URL(req.url, "http://localhost");
    try {
      if (test && url.pathname.startsWith("/__mock/")) {
        if (req.method === "GET" && url.pathname === "/__mock/trace")
          return send(res, response(200, trace));
        if (req.method === "POST" && url.pathname === "/__mock/reset") {
          reset();
          return send(res, response(204));
        }
        if (req.method === "POST" && url.pathname === "/__mock/scenario") {
          Object.assign(scenarios, await json(req));
          return send(res, response(204));
        }
        if (req.method === "POST" && url.pathname === "/__mock/fault") {
          const fault = await json(req);
          if (!methods.has(fault.operation))
            return send(
              res,
              failure(400, "INVALID_OPERATION", "Unknown operation"),
            );
          faults.set(fault.operation, fault);
          return send(res, response(204));
        }
      }
      const route = routes.find(
        (entry) =>
          entry.method === req.method && entry.pattern.test(url.pathname),
      );
      if (!route)
        return send(
          res,
          failure(
            404,
            "NOT_FOUND",
            "This mock route is unavailable on the current branch.",
          ),
        );
      const params = route.pattern.exec(url.pathname)?.groups ?? {};
      const body = await json(req);
      const ctx = {
        body,
        params,
        query: url.searchParams,
        headers: req.headers,
        state,
        scenarios,
        id,
      };
      const authorized =
        route.publicRoute || state.authorize?.(req.headers.authorization);
      const externalKey =
        route.operation.startsWith("GET /api/projects/{p}/v{v}/records") &&
        req.headers["x-api-key"] &&
        state.authorizeKey?.(ctx);
      ctx.externalKey = externalKey;
      const fault = faults.get(route.operation);
      let result;
      if (!authorized && !externalKey) {
        result = failure(401, "UNAUTHENTICATED", "Sign in to continue.");
      } else if (fault && fault.times > 0 && faultMatches(fault, ctx)) {
        fault.times--;
        if (fault.delay)
          await new Promise((resolve) => setTimeout(resolve, fault.delay));
        if (fault.after && fault.status) await route.handle(ctx);
        result = fault.status
          ? failure(
              fault.status,
              fault.code ?? "TEMPORARY",
              "Temporary mock response",
              fault.details,
            )
          : await route.handle(ctx);
      } else {
        result = await route.handle(ctx);
      }
      if (test && trace.length < 4000) {
        trace.push({
          operation: route.operation,
          params,
          query: [...ctx.query],
          request: redact(body),
          status: result.status,
          body: redact(result.data),
        });
      }
      send(res, result);
    } catch (error) {
      console.error(
        "Mock handler error:",
        req.method,
        url.pathname,
        error.name,
      );
      if (!res.headersSent)
        send(res, failure(500, "MOCK_ERROR", "Mock handler failed."));
      else res.end();
    }
  });
}

function faultMatches(fault, { params, query }) {
  return (
    Object.entries(fault.params ?? {}).every(
      ([key, value]) => params[key] === value,
    ) &&
    Object.entries(fault.query ?? {}).every(
      ([key, value]) => query.get(key) === value,
    )
  );
}

if (
  process.argv[1] &&
  pathToFileURL(process.argv[1]).href === import.meta.url
) {
  const port = Number(process.env.WEAVO_MOCK_PORT ?? 18081);
  const server = await createMockApi({
    test: process.env.WEAVO_MOCK_TEST === "1",
  });
  server.listen(port, "127.0.0.1", () =>
    console.log(`Weavo mock API listening on http://127.0.0.1:${port}`),
  );
}
