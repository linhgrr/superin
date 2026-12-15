"use client";
import { useRef, type ReactNode } from "react";
import { Drawer } from "vaul";

/** Closes the enclosing Sheet through its own slide-out, so `onClosed` fires after it. */
export const SheetClose = Drawer.Close;

export function Sheet({
  open,
  onOpenChange,
  onClosed,
  title,
  bare,
  dismissible = true,
  onEscapeKeyDown,
  onPointerDownOutside,
  onCloseAutoFocus,
  children,
}: {
  open: boolean;
  onOpenChange: (open: boolean) => void;
  /** After a close the sheet itself made (scrim, swipe, SheetClose) has slid out; not after `open` turned false from outside. */
  onClosed?: () => void;
  title: string;
  /** The content draws its own heading and margins: the title is for assistive tech only, and the
   *  content runs edge to edge (an InsetGroup brings its own margin). */
  bare?: boolean;
  /** false: no scrim tap, Escape or swipe closes it, and a drag does not move it (vaul refuses it at
   *  press). Only an outside `open=false` does. */
  dismissible?: boolean;
  /** preventDefault keeps the sheet up: a dialog nested in it handles that Escape itself. */
  onEscapeKeyDown?: (e: KeyboardEvent) => void;
  /** A press on the scrim (anything outside the sheet); preventDefault keeps the sheet up. */
  onPointerDownOutside?: (e: Event) => void;
  /** preventDefault keeps the focus where it is instead of returning it to the opener. */
  onCloseAutoFocus?: (e: Event) => void;
  children: ReactNode;
}) {
  // These controlled sheets have no Drawer.Trigger for Radix to restore.
  const opener = useRef<HTMLElement | null>(null);
  const panel = useRef<HTMLDivElement>(null);
  return (
    <Drawer.Root open={open} dismissible={dismissible} onOpenChange={onOpenChange} onAnimationEnd={(o) => !o && onClosed?.()}>
      <Drawer.Portal>
        <Drawer.Overlay className="fixed inset-0 bg-scrim" />
        {/* Cards inside read as elevated (SuperinSheet's card = elevatedCard): in dark the sheet is the card colour. */}
        <Drawer.Content
          ref={panel}
          aria-describedby={undefined}
          onEscapeKeyDown={onEscapeKeyDown}
          onPointerDownOutside={onPointerDownOutside}
          onOpenAutoFocus={(event) => {
            opener.current = document.activeElement instanceof HTMLElement ? document.activeElement : null;
            // Start inside the modal without opening a software keyboard on the first field.
            event.preventDefault();
            panel.current?.focus({ preventScroll: true });
          }}
          onCloseAutoFocus={(event) => {
            onCloseAutoFocus?.(event);
            if (event.defaultPrevented || !opener.current?.isConnected) return;
            event.preventDefault();
            opener.current.focus({ preventScroll: true });
          }}
          className={`[--c-card:var(--c-elevated)] fixed inset-x-0 bottom-0 mx-auto flex w-full max-w-[640px] border border-hairline max-h-[90%] flex-col rounded-t-xl bg-sheet ${bare ? "" : "px-4"} pt-2 pb-[max(16px,env(safe-area-inset-bottom))] outline-none`}
        >
          <div className="mx-auto mb-3 h-1 w-9 shrink-0 rounded-full bg-gray-fill" />
          <Drawer.Title className={bare ? "sr-only" : "text-title-large text-label"}>{title}</Drawer.Title>
          <div className="mt-3 overflow-y-auto">{children}</div>
        </Drawer.Content>
      </Drawer.Portal>
    </Drawer.Root>
  );
}
