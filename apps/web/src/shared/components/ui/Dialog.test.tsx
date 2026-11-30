import {
  act,
  fireEvent,
  render,
  screen,
  waitFor,
} from "@testing-library/react";
import { useState } from "react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { AlertDialog, Dialog } from "./index";

describe("Dialog", () => {
  const close = vi.fn(function (this: HTMLDialogElement) {
    this.removeAttribute("open");
  });
  beforeEach(() => {
    close.mockClear();
    const showModal = vi.fn(function (this: HTMLDialogElement) {
      this.setAttribute("open", "");
    });
    Object.defineProperty(HTMLDialogElement.prototype, "showModal", {
      configurable: true,
      value: showModal,
    });
    Object.defineProperty(HTMLDialogElement.prototype, "close", {
      configurable: true,
      value: close,
    });
  });
  afterEach(() => {
    Reflect.deleteProperty(HTMLDialogElement.prototype, "showModal");
    Reflect.deleteProperty(HTMLDialogElement.prototype, "close");
  });

  it("확인 대화상자는 취소 요청을 부모에 전달한다", () => {
    function Example() {
      const [open, setOpen] = useState(true);
      return (
        <AlertDialog
          open={open}
          onOpenChange={setOpen}
          title="삭제할까요?"
          description="되돌릴 수 없습니다."
        />
      );
    }
    render(<Example />);
    const dialog = screen.getByRole("alertdialog", { name: "삭제할까요?" });
    expect(dialog).toHaveAccessibleDescription("되돌릴 수 없습니다.");
    fireEvent(
      dialog,
      new Event("cancel", { bubbles: false, cancelable: true }),
    );
    expect(close).toHaveBeenCalled();
  });

  it("restores focus when Escape unmounts a drawer", async () => {
    function Example() {
      const [open, setOpen] = useState(false);
      return (
        <main>
          <h1>Records</h1>
          <button onClick={() => setOpen(true)}>Open record</button>
          {open && (
            <Dialog
              open
              title="Record details"
              placement="drawer"
              onOpenChange={setOpen}
            />
          )}
        </main>
      );
    }

    render(<Example />);
    const opener = screen.getByRole("button", { name: "Open record" });
    opener.focus();
    fireEvent.click(opener);
    const dialog = screen.getByRole("dialog", { name: "Record details" });
    screen.getByRole("button", { name: "Close" }).focus();
    fireEvent(dialog, new Event("cancel", { cancelable: true }));
    await waitFor(() => expect(opener).toHaveFocus());
  });

  it("이미 다시 열린 대화상자는 늦게 도착한 닫힘 이벤트를 무시한다", () => {
    const onOpenChange = vi.fn();
    const dialogElement = (open: boolean) => (
      <AlertDialog
        open={open}
        onOpenChange={onOpenChange}
        title="삭제할까요?"
      />
    );
    const { rerender } = render(dialogElement(true));
    const dialog = screen.getByRole("alertdialog");
    rerender(dialogElement(false));
    rerender(dialogElement(true));

    fireEvent(dialog, new Event("close"));
    expect(dialog).toHaveAttribute("open");
    expect(onOpenChange).not.toHaveBeenCalled();

    dialog.removeAttribute("open");
    fireEvent(dialog, new Event("close"));
    expect(onOpenChange).toHaveBeenCalledExactlyOnceWith(false);
  });
  it("retains the selected drawer content until its exit motion has finished", async () => {
    const onExitComplete = vi.fn();
    const exit = Promise.withResolvers<void>();
    const element = (open: boolean) => (
      <Dialog
        open={open}
        placement="drawer"
        title="Source removal"
        description="https://example.test/source"
        onOpenChange={vi.fn()}
        onExitComplete={onExitComplete}
      />
    );
    const view = render(element(true));
    const dialog = screen.getByRole("dialog");
    Object.defineProperty(dialog, "getAnimations", {
      value: () => [{ finished: exit.promise }],
    });

    view.rerender(element(false));

    expect(dialog).not.toHaveAttribute("open");
    expect(dialog).toHaveTextContent("https://example.test/source");
    expect(onExitComplete).not.toHaveBeenCalled();

    await act(async () => {
      exit.resolve();
    });
    expect(onExitComplete).toHaveBeenCalledOnce();
  });
});
