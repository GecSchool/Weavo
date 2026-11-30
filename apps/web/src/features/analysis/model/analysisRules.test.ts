import { describe, expect, it } from "vitest";
import {
  changeDetailTarget,
  connectorChange,
  createEmptyDetail,
  reapplyFieldConnector,
} from "./fieldConnectorRules";
import {
  fieldChange,
  reapplyCommonField,
  validateField,
} from "./commonFieldRules";
import { reapplyListNavigation } from "./listNavigationRules";
import type {
  AnalysisField,
  FieldConnector,
  ListNavigation,
} from "../types/analysis";

const field: AnalysisField = {
  field_id: "title",
  api_name: "title",
  display_name: "Title",
  type: "string",
  description: null,
  display_order: 0,
  nullable: true,
};

describe("analysis draft changes", () => {
  it("rejects reserved and duplicate API names and sends only the intended field change", () => {
    expect(validateField({ ...field, api_name: "source_id" }, [])).toMatch(
      /non-reserved/,
    );
    expect(validateField({ ...field, api_name: "source_url" }, [])).toMatch(
      /non-reserved/,
    );
    expect(
      validateField({ ...field, api_name: "other" }, [
        { ...field, field_id: "other", api_name: "other" },
      ]),
    ).toMatch(/already in use/);
    expect(
      fieldChange({ ...field, display_name: "Document title" }, field),
    ).toEqual({
      fields: [{ field_id: "title", display_name: "Document title" }],
    });
    expect(fieldChange(field, field)).toEqual({});
  });

  it("requires matched returns for modal and new-tab targets and clears detail navigation when an item is absent", () => {
    const modal = changeDetailTarget(createEmptyDetail(), "MODAL");
    expect(modal.open.type).toBe("CLICK");
    expect(modal.return).toEqual({
      type: "CLOSE",
      selector: "",
      wait_selector: "",
    });
    const tab = changeDetailTarget(modal, "NEW_TAB");
    expect(tab.return).toEqual({ type: "CLOSE_TAB", wait_selector: "" });
    expect(
      connectorChange("source", {
        field_id: "title",
        location: "ABSENT",
        detail_navigation: tab,
      }),
    ).toEqual({
      source_rules: [
        {
          project_source_id: "source",
          field_connectors: [
            {
              field_id: "title",
              location: "ABSENT",
              selector: null,
              extract: null,
              parser: null,
              detail_navigation: null,
            },
          ],
        },
      ],
    });
  });

  it("takes unchanged common-field properties from the latest candidate", () => {
    const latest = {
      ...field,
      api_name: "page_title",
      description: "New description",
    };
    const rebased = reapplyCommonField(
      field,
      { ...field, display_name: "Notice title" },
      latest,
    );
    expect(rebased).toEqual({ ...latest, display_name: "Notice title" });
    expect(fieldChange(rebased, latest)).toEqual({
      fields: [{ field_id: "title", display_name: "Notice title" }],
    });
  });

  it("retains server extraction and parser changes when reapplying a CSS selector", () => {
    const base: FieldConnector = {
      field_id: field.field_id,
      location: "LIST",
      selector: ".title",
      extract: { type: "TEXT", attribute: null },
    };
    const edit = { ...base, selector: ".notice-title" };
    const current: FieldConnector = {
      ...base,
      extract: { type: "ATTRIBUTE", attribute: "title" },
      parser: { code: "current parser" },
    };
    expect(reapplyFieldConnector(base, edit, current)).toEqual({
      ...current,
      selector: edit.selector,
    });
    expect(
      reapplyFieldConnector(base, edit, { ...current, location: "ABSENT" }),
    ).toBeUndefined();
  });

  it("preserves independent detail changes and protects an edited action from a different server target", () => {
    const detail = createEmptyDetail();
    const base: FieldConnector = {
      field_id: field.field_id,
      location: "DETAIL",
      selector: ".value",
      detail_navigation: detail,
    };
    const edited: FieldConnector = {
      ...base,
      detail_navigation: {
        ...detail,
        open: { ...detail.open, selector: ".article-link" },
      },
    };
    const serverDetail = {
      ...detail,
      access: { ...detail.access, wait_selector: ".article" },
    };
    expect(
      reapplyFieldConnector(base, edited, {
        ...base,
        detail_navigation: serverDetail,
      }),
    ).toMatchObject({
      detail_navigation: {
        access: { wait_selector: ".article" },
        open: { selector: ".article-link" },
      },
    });
    expect(
      reapplyFieldConnector(base, edited, {
        ...base,
        detail_navigation: changeDetailTarget(serverDetail, "NEW_TAB"),
      }),
    ).toBeUndefined();
  });

  it("reapplies only changed navigation fields and checks incompatible pagination kinds", () => {
    const base: ListNavigation = {
      list_url: "https://example.test/list",
      list_access: { method: "BROWSER", wait_selector: ".list" },
      initial_actions: [],
      item_selector: ".row",
      pagination: {
        type: "CLICK_NEXT",
        selector: ".next",
        wait_selector: ".row",
      },
    };
    const edited = {
      ...base,
      pagination: { ...base.pagination, selector: ".button-next" },
    };
    const latest = {
      ...base,
      item_selector: ".current-row",
      pagination: { ...base.pagination, wait_selector: ".updated" },
    };
    expect(reapplyListNavigation(base, edited, latest)).toEqual({
      ...latest,
      pagination: { ...latest.pagination, selector: ".button-next" },
    });
    expect(
      reapplyListNavigation(base, edited, {
        ...latest,
        pagination: { type: "SCROLL", wait_selector: ".updated" },
      }),
    ).toBeUndefined();
    expect(
      reapplyListNavigation(base, edited, {
        ...latest,
        list_access: { method: "HTTP" },
        pagination: {
          type: "NEXT_LINK",
          selector: ".next",
          url_attribute: "href",
        },
      }),
    ).toBeUndefined();
  });
});
