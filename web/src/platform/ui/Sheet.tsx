"use client";
import type { ReactNode } from "react";
import { Drawer } from "vaul";

export function Sheet({
  open,
  onOpenChange,
  title,
  children,
}: {
  open: boolean;
  onOpenChange: (open: boolean) => void;
  title: string;
  children: ReactNode;
}) {
  return (
    <Drawer.Root open={open} onOpenChange={onOpenChange}>
      <Drawer.Portal>
        <Drawer.Overlay className="fixed inset-0 bg-label/40" />
        <Drawer.Content
          aria-describedby={undefined}
          className="fixed inset-x-0 bottom-0 flex max-h-[90%] flex-col rounded-t-xl bg-sheet px-4 pt-2 pb-[max(16px,env(safe-area-inset-bottom))] outline-none"
        >
          <div className="mx-auto mb-3 h-1 w-9 shrink-0 rounded-full bg-gray-fill" />
          <Drawer.Title className="text-title-large text-label">{title}</Drawer.Title>
          <div className="mt-3 overflow-y-auto">{children}</div>
        </Drawer.Content>
      </Drawer.Portal>
    </Drawer.Root>
  );
}
