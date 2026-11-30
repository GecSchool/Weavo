import { afterAll, beforeAll, expect, it, vi } from "vitest";
import { fireEvent, render, screen } from "@testing-library/react";
import { FilterDialog } from "./FilterDialog";

beforeAll(() => {
  Object.defineProperties(HTMLDialogElement.prototype, {
    showModal: {
      configurable: true,
      value(this: HTMLDialogElement) {
        this.open = true;
      },
    },
    close: {
      configurable: true,
      value(this: HTMLDialogElement) {
        this.open = false;
      },
    },
  });
});
afterAll(() => {
  Reflect.deleteProperty(HTMLDialogElement.prototype, "showModal");
  Reflect.deleteProperty(HTMLDialogElement.prototype, "close");
});

it.each(["boolean", "string"] as const)(
  "associates the validation error with the %s filter control",
  (type) => {
    render(
      <FilterDialog
        fields={[
          {
            fieldId: "example",
            apiName: "example",
            displayName: "Example",
            type,
          },
        ]}
        filters={[{ field: "example", operator: "eq", value: "true" }]}
        close={vi.fn()}
        onAdd={vi.fn()}
      />,
    );
    const control = screen.getByLabelText("Value", { exact: true });
    fireEvent.click(screen.getByRole("button", { name: "Apply filter" }));
    expect(
      screen.getByText(
        type === "boolean"
          ? "Enter a value that matches the selected field and operator."
          : "Remove the existing condition for the same field and operator first.",
      ),
    ).toBeVisible();
    expect(control).toHaveAttribute("aria-invalid", "true");
    expect(control).toHaveAttribute(
      "aria-describedby",
      "record-filter-value-feedback",
    );
  },
);
