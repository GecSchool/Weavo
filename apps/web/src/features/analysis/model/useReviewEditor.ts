import { useState } from "react";
import type {
  AnalysisField,
  AnalysisSnapshot,
  CandidateChanges,
} from "../types/analysis";
import type { EditorSelection } from "../types/analysisEditor";
import type { useAnalysisReview } from "./useAnalysisReview";

export function useReviewEditor(
  review: Pick<ReturnType<typeof useAnalysisReview>, "save" | "setNotice">,
  snapshot: AnalysisSnapshot | undefined,
  fields: AnalysisField[],
  editBlocked: boolean,
) {
  const [editor, setEditor] = useState<EditorSelection>();
  function save(
    changes: CandidateChanges,
    revision = snapshot?.candidate_revision ?? 0,
  ) {
    if (!editBlocked) {
      review.setNotice("");
      review.save.mutate(
        { revision, changes },
        { onSuccess: () => setEditor(undefined) },
      );
    }
  }

  function selectEditor(selection: EditorSelection) {
    if (editBlocked) return;
    review.save.reset();
    review.setNotice("");
    setEditor(selection);
  }

  function addField() {
    selectEditor({
      type: "field",
      existing: false,
      field: {
        field_id: crypto.randomUUID(),
        api_name: "",
        display_name: "",
        type: "string",
        description: null,
        nullable: true,
        display_order:
          Math.max(-1, ...fields.map(({ display_order }) => display_order)) + 1,
      },
    });
  }

  function editField(field: AnalysisField) {
    selectEditor({ type: "field", existing: true, field });
  }

  return {
    editor,
    closeEditor: () => setEditor(undefined),
    save,
    selectEditor,
    addField,
    editField,
  };
}
