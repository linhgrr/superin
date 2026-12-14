import type { ReactNode } from "react";

/** "All apps", "Suggested": a Title 2 heading over an inset group, aligned with the large title (StoreSectionTitle). */
export function SectionTitle({ children }: { children: ReactNode }) {
  return <h2 className="mx-4 mt-6 mb-2 text-title-large text-label">{children}</h2>;
}
