import type { ReactNode } from "react";

/**
 * A group's label above an inset group (Components.kt SectionHeader): an uppercase footnote in label2.
 * CSS uppercases it, so the DOM keeps the caller's case and a screen reader does not spell it out.
 * 32px start = the group's 16px margin plus a row's 16px padding, lining up with the row text.
 */
export function SectionHeader({ children }: { children: ReactNode }) {
  return <h2 className="ms-8 mt-5 mb-2 text-body-small text-label2 uppercase">{children}</h2>;
}
