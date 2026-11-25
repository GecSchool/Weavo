import { failure, response } from "../http.mjs";
import { missingProject, ownedProject } from "./projects.mjs";

const base = "/api/projects/{p}/v{v}/records";
const systemFields = ["record_id", "source_id", "source_url", "collected_at"];

function coerce(value, type) {
  if (type === "number") return Number(value);
  if (type === "boolean") return value === "true";
  return value;
}

function compare(operator, current, expected) {
  if (operator === "is_null")
    return (current == null) === (expected === "true");
  if (current == null) return false;
  if (operator === "eq") return current === expected;
  if (operator === "contains")
    return String(current).toLowerCase().includes(expected.toLowerCase());
  return {
    gt: current > expected,
    gte: current >= expected,
    lt: current < expected,
    lte: current <= expected,
  }[operator];
}

function resolve(ctx) {
  const project = ctx.externalKey
    ? ctx.state.projects.get(ctx.params.p)
    : ownedProject(ctx);
  if (
    ctx.externalKey &&
    project &&
    ["DELETING", "DELETE_FAILED"].includes(project.status)
  )
    return {
      error: failure(
        403,
        "PROJECT_UNAVAILABLE",
        "This project is not available.",
      ),
    };
  if (!project?.schema) return { error: missingProject() };
  if (
    project.removedVersions.has(Number(ctx.params.v)) ||
    ctx.scenarios.versionRetired
  ) {
    return {
      error: failure(
        410,
        "API_VERSION_RETIRED",
        "This API version is no longer active.",
      ),
    };
  }
  if (project.schema.schema_version !== Number(ctx.params.v))
    return { error: missingProject() };
  if (ctx.externalKey && ctx.scenarios.keyLimited)
    return {
      error: {
        ...failure(
          429,
          "RATE_LIMIT_EXCEEDED",
          "Try again after the limit resets.",
        ),
        headers: { "Retry-After": "60" },
      },
    };
  const fields = new Map(
    project.schema.fields.map((field) => [field.api_name, field.type]),
  );
  const requested = ctx.query.get("fields")?.split(",") ?? [...fields.keys()];
  if (requested.some((field) => !fields.has(field)))
    return { error: failure(400, "INVALID_FIELD", "Unknown field.") };
  const projection = [...systemFields, ...requested];
  const projectRecord = (record) =>
    Object.fromEntries(
      projection.map((field) => [field, record[field] ?? null]),
    );
  return { project, projectRecord, fields };
}

export function register({ route }) {
  route("GET", base, (ctx) => {
    const { error, project, projectRecord, fields } = resolve(ctx);
    if (error) return error;
    const { query } = ctx;
    const sort = query.get("sort_by") ?? "record_id";
    const order = query.get("sort_order") ?? "asc";
    const limit = Number(
      query.get("limit") ?? (ctx.scenarios.smallPages ? 1 : 100),
    );
    if (
      (!systemFields.includes(sort) && !fields.has(sort)) ||
      !["asc", "desc"].includes(order) ||
      !Number.isInteger(limit) ||
      limit < 1 ||
      limit > 500
    ) {
      return failure(400, "INVALID_QUERY", "Check sort and limit.");
    }
    const filters = [];
    for (const [name, value] of query) {
      if (!name.startsWith("filter")) continue;
      const match =
        /^filter\[([^\]]+)\]\[(eq|contains|gt|gte|lt|lte|is_null)\]$/.exec(
          name,
        );
      if (!match || (!systemFields.includes(match[1]) && !fields.has(match[1])))
        return failure(400, "INVALID_FILTER", "Check the filter.");
      const [, field, operator] = match;
      filters.push({
        field,
        operator,
        expected:
          operator === "is_null"
            ? value
            : coerce(
                value,
                fields.get(field) ??
                  (field === "record_id" ? "number" : "string"),
              ),
      });
    }
    const datasetRevision =
      project.datasetRevision + (ctx.scenarios.bumpDataset ?? 0);
    const fingerprint = JSON.stringify(
      [...query.entries()].filter(([key]) => key !== "cursor"),
    );
    let offset = 0;
    const cursor = query.get("cursor");
    if (cursor) {
      try {
        const [revision, criteria, start] = JSON.parse(
          Buffer.from(cursor, "base64url").toString(),
        );
        if (
          revision !== datasetRevision ||
          criteria !== fingerprint ||
          ctx.scenarios.cursorConflict ||
          !Number.isInteger(start) ||
          start < 0
        )
          throw new Error();
        offset = start;
      } catch {
        return failure(
          409,
          "DATASET_CHANGED",
          "The data changed. Restart from the first page.",
        );
      }
    }
    const direction = order === "asc" ? 1 : -1;
    const records = project.records
      .filter((r) =>
        filters.every((f) => compare(f.operator, r[f.field], f.expected)),
      )
      .sort((a, b) => {
        if (a[sort] == null)
          return b[sort] == null ? (a.record_id - b.record_id) * direction : 1;
        if (b[sort] == null) return -1;
        return (
          (a[sort] === b[sort]
            ? a.record_id - b.record_id
            : a[sort] < b[sort]
              ? -1
              : 1) * direction
        );
      });
    const data = records.slice(offset, offset + limit).map(projectRecord);
    const hasMore = records.length > offset + limit;
    return response(200, {
      data,
      meta: {
        schema_version: project.schema.schema_version,
        dataset_revision: datasetRevision,
        returned_count: data.length,
        has_more: hasMore,
        next_cursor: hasMore
          ? Buffer.from(
              JSON.stringify([datasetRevision, fingerprint, offset + limit]),
            ).toString("base64url")
          : null,
      },
    });
  });
  route("GET", base + "/{r}", (ctx) => {
    const { error, project, projectRecord } = resolve(ctx);
    if (error) return error;
    const record = project.records.find(
      (r) => r.record_id === Number(ctx.params.r),
    );
    return record && !ctx.scenarios.recordMissing
      ? response(200, { data: projectRecord(record) })
      : failure(
          404,
          "RECORD_NOT_FOUND",
          "The requested record is unavailable.",
        );
  });
}
