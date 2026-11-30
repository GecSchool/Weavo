import {
  array,
  choice,
  integer,
  invalid,
  nullable,
  object,
  optionalString,
  string,
} from "./analysisResponseValues";
import type {
  AnalysisError,
  AnalysisSample,
  AnalysisSource,
  SampleField,
} from "../types/analysis";

function parseError(value: unknown): AnalysisError {
  const data = object(value);
  return {
    code: string(data.code),
    message: optionalString(data.message),
    stage: optionalString(data.stage),
  };
}

function parseSampleField(value: unknown): SampleField {
  const data = object(value);
  const normalized = data.value;
  if (
    normalized !== null &&
    typeof normalized !== "string" &&
    typeof normalized !== "number" &&
    typeof normalized !== "boolean"
  )
    throw invalid();
  const status = choice(data.status, ["SUCCESS", "ABSENT", "FAILED"]);
  const error = nullable(data.error, parseError);
  if ((status === "FAILED") !== (error !== null)) throw invalid();
  return {
    field_id: string(data.field_id),
    raw_values: array(data.raw_values, string),
    match_count: nullable(data.match_count, integer),
    value: normalized,
    status,
    error,
    failure_expires_at: nullable(data.failure_expires_at, string),
  };
}

function parseSample(value: unknown): AnalysisSample {
  const data = object(value);
  return {
    sample_index: integer(data.sample_index),
    source_url: nullable(data.source_url, string),
    fields: array(data.fields, parseSampleField),
  };
}

export function parseSource(value: unknown): AnalysisSource {
  const data = object(value);
  return {
    project_source_id: string(data.project_source_id),
    status: string(data.status),
    validation_revision: nullable(data.validation_revision, integer),
    sample_revision: nullable(data.sample_revision, integer),
    samples: array(data.samples, parseSample),
    error: nullable(data.error, parseError),
  };
}
