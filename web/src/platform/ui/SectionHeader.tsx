import type { ReactNode } from "react";

/** Group labels align with the card edge. */
export function SectionHeader({ children }: { children: ReactNode }) {
  return <h2 className="mx-4 mt-6 mb-2 text-label-large text-label2">{children}</h2>;
}
