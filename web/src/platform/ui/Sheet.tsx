"use client";
import type { ReactNode } from "react";
import { Drawer } from "vaul";

/** Closes the enclosing Sheet through its own slide-out, so `onClosed` fires after it. */
export const SheetClose = Drawer.Close;

export function Sheet({
  open,
  onOpenChange,
  onClosed,
  title,
  children,
}: {
  open: boolean;
  onOpenChange: (open: boolean) => void;
  /** After a close the sheet itself made (scrim, swipe, SheetClose) has slid out; not after `open` turned false from outside. */
  onClosed?: () => void;
  title: string;
  children: ReactNode;
}) {
  return (
    <Drawer.Root open={open} onOpenChange={onOpenChange} onAnimationEnd={(o) => !o && onClosed?.()}>
      <Drawer.Portal>
        <Drawer.Overlay className="fixed inset-0 bg-label/40" />
        {/* Cards inside read as elevated (SuperinSheet's card = elevatedCard): in dark the sheet is the card colour. */}
        <Drawer.Content
          aria-describedby={undefined}
          className="[--c-card:var(--c-elevated)] fixed inset-x-0 bottom-0 flex max-h-[90%] flex-col rounded-t-xl bg-sheet px-4 pt-2 pb-[max(16px,env(safe-area-inset-bottom))] outline-none"
        >
          <div className="mx-auto mb-3 h-1 w-9 shrink-0 rounded-full bg-gray-fill" />
          <Drawer.Title className="text-title-large text-label">{title}</Drawer.Title>
          <div className="mt-3 overflow-y-auto">{children}</div>
        </Drawer.Content>
      </Drawer.Portal>
    </Drawer.Root>
  );
}
