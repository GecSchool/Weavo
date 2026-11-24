import { RadioGroup } from "@/shared/components/ui/RadioGroup";
import { useContext } from "react";
import {
  changeExtractionKind,
  changeFieldLocation,
  createEmptyDetail,
} from "../model/analysisRules";
import { type FieldConnector } from "../types/analysis";
import { DetailInputs } from "./DetailInputs";
import { RuleInput } from "./RuleInput";
import { RuleIssueIds } from "./RuleIssueContext";
import { RuleSelect } from "./RuleSelect";

const fieldLocations = [
  { value: "LIST", label: "List page" },
  { value: "DETAIL", label: "Detail page" },
  { value: "ABSENT", label: "Not present" },
] as const;

export function ConnectorInputs({
  rule,
  onChange,
}: {
  rule: FieldConnector;
  onChange: (rule: FieldConnector) => void;
}) {
  const detail = rule.detail_navigation ?? createEmptyDetail();
  const issues = useContext(RuleIssueIds);
  return (
    <>
      <RadioGroup
        name="field-location"
        legend="Field location"
        layout="inline"
        className="min-w-0"
        aria-invalid={issues.has("location") || undefined}
        aria-describedby={issues.get("location")}
        options={fieldLocations}
        value={rule.location}
        onValueChange={(value) => {
          const location = fieldLocations.find(
            (option) => option.value === value,
          )?.value;
          if (location) onChange(changeFieldLocation(rule, location));
        }}
      />
      {rule.location !== "ABSENT" && (
        <>
          <RuleInput
            path="selector"
            label={
              rule.location === "DETAIL"
                ? "Detail page CSS selector"
                : "List page CSS selector"
            }
            value={rule.selector ?? ""}
            onChange={(selector) => onChange({ ...rule, selector })}
          />
          <details
            className="text-body-sm"
            open={
              issues.has("extract") ||
              issues.has("extract.attribute") ||
              issues.has("extract.type") ||
              undefined
            }
          >
            <summary className="cursor-pointer">Extraction options</summary>
            <div className="mt-2 grid gap-3">
              <RuleSelect
                label="Extract"
                path="extract.type"
                value={rule.extract?.type ?? "TEXT"}
                options={["TEXT", "ATTRIBUTE"]}
                onChange={(type) => onChange(changeExtractionKind(rule, type))}
              />
              {rule.extract?.type === "ATTRIBUTE" && (
                <RuleInput
                  label="Attribute name"
                  path="extract.attribute"
                  value={rule.extract.attribute}
                  onChange={(attribute) =>
                    onChange({
                      ...rule,
                      extract: { type: "ATTRIBUTE", attribute },
                    })
                  }
                />
              )}
            </div>
          </details>
        </>
      )}
      {rule.location === "DETAIL" && (
        <DetailInputs
          detail={detail}
          onChange={(detail_navigation) =>
            onChange({ ...rule, detail_navigation })
          }
        />
      )}
    </>
  );
}
