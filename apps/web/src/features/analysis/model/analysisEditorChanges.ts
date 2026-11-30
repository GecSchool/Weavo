import type {
  AnalysisField,
  CandidateChanges,
  FieldConnector,
  ListNavigation,
} from "../types/analysis";
import { fieldChange, validateField } from "./commonFieldRules";
import { connectorChange, validateConnector } from "./fieldConnectorRules";
import { validateListNavigation } from "./listNavigationRules";

type PreparedEdit = { changes: CandidateChanges } | { error: string };

export function prepareFieldEdit(
  field: AnalysisField,
  fields: AnalysisField[],
  baseline?: AnalysisField,
): PreparedEdit {
  const normalized = {
    ...field,
    api_name: field.api_name.trim(),
    display_name: field.display_name.trim(),
  };
  const error = validateField(normalized, fields);
  return error ? { error } : { changes: fieldChange(normalized, baseline) };
}

export function prepareConnectorEdit(
  sourceId: string,
  connector: FieldConnector,
): PreparedEdit {
  const error = validateConnector(connector);
  return error ? { error } : { changes: connectorChange(sourceId, connector) };
}

export function prepareNavigationEdit(
  sourceId: string,
  navigation: ListNavigation,
): PreparedEdit {
  const normalized = navigation;
  const error = validateListNavigation(normalized);
  return error
    ? { error }
    : {
        changes: {
          source_rules: [
            { project_source_id: sourceId, navigation: normalized },
          ],
        },
      };
}
